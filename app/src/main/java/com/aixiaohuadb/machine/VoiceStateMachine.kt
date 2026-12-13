package com.aixiaohuadb.machine

import com.aixiaohuadb.config.AppConfig
import com.aixiaohuadb.inference.api.CommandResult
import com.aixiaohuadb.inference.api.ControlWord
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** 10 个机态 + C1 真退出过渡态 + 语音物理销毁后的 DISABLED 末位态 */
enum class VoiceState {
    IDLE, LISTEN, VERIFY, CMD_WINDOW, CONTINUOUS_LISTEN, EXECUTE, COOLDOWN,
    PAUSED, RECOG_OFF, MANUAL_SILENT, ERROR, UNLOAD_WAKE,
    DISABLED,
}

sealed class VoiceEvent {
    data object Start : VoiceEvent()
    data object CoarseHit : VoiceEvent()
    data object FineHit : VoiceEvent()
    data class WakeVerified(val sim: Float) : VoiceEvent()
    data object WakeRejected : VoiceEvent()
    data object SilenceTimeout : VoiceEvent()
    data class ControlDetected(val word: ControlWord, val sim: Float) : VoiceEvent()
    data object ExitConfirmed : VoiceEvent()
    data class CommandDetected(val result: CommandResult, val sim: Float) : VoiceEvent()
    data object Rejected : VoiceEvent()
    data object ExecSucceeded : VoiceEvent()
    data object ExecFailed : VoiceEvent()
    data object CooldownElapsed : VoiceEvent()
    data object PauseTimeout : VoiceEvent()
    data object ManualResume : VoiceEvent()
    /** 开启一直监听：直接听指令词，执行/冷却后自动复归，不再需要唤醒词或 3s 窗。 */
    data object ContinuousListeningEnabled : VoiceEvent()
    /** 退出一直监听：只回到唤醒词监听，不停麦克风、不卸载模型。 */
    data object ContinuousListeningDisabled : VoiceEvent()
    data object ExitGame : VoiceEvent()
    data class Error(val cause: Throwable) : VoiceEvent()
}

enum class FeedbackType { SUCCESS, WARN, ERROR, INFO }

sealed class SideEffect {
    data object LoadModels : SideEffect()
    data object UnloadModels : SideEffect()
    data object StartCapture : SideEffect()
    data object StopCapture : SideEffect()
    data class Execute(val commandId: Int) : SideEffect()
    data class Feedback(val type: FeedbackType, val text: String) : SideEffect()
    data object RequestConfirmExit : SideEffect()
    data class Telemetry(val dim: String, val name: String) : SideEffect()
}

/**
 * **QUARANTINED / 非产品面。**
 *
 * 产品听窗、一直听、MacroHit→执行 由
 * [com.aixiaohuadb.voice.session.VoiceSessionMachine] + [com.aixiaohuadb.voice.VoiceCoordinator]
 * 驱动；[com.aixiaohuadb.domain.RecognitionPipeline] 的 ASR 武装读会话听窗模式，
 * 不再依赖本机 `CMD_WINDOW` / `CONTINUOUS_LISTEN` 作为产品路径。
 *
 * 仍保留的原因（债务，见 docs/RUNTIME.md）：
 * - [com.aixiaohuadb.voice.VoiceLifecycleController] 的 enterVoiceMode / 控制词落地
 * - CLASSIFIER / debug 唤醒 → 指令窗（会话 Idle 时的 legacy OR）
 * - [ControlActionHandler] 消费 SideEffect.Execute 的槽位回退路径
 * - AppViewModel / 通知调试注入
 *
 * 禁止：首页「开听/一直听」再对本机双写 WakeVerified / ContinuousListeningEnabled。
 *
 * 不变式：MANUAL_SILENT 下除 ManualResume / ExitGame 外忽略一切事件；
 * C1 执行时先 emit UnloadModels + StopCapture，再进入 MANUAL_SILENT。
 */
class VoiceStateMachine(
    private val configProvider: () -> AppConfig = { AppConfig.DEFAULT },
    private val commandNameProvider: (Int) -> String = { "宏 $it" },
) {
    constructor(config: AppConfig) : this({ config })

    private val config: AppConfig get() = configProvider()
    private val _state = MutableStateFlow(VoiceState.IDLE)
    val state: StateFlow<VoiceState> = _state.asStateFlow()

    /**
     * 持续监听是叠加在语音机态上的模式开关，而不是第三个语音总开关：
     * true 时 EXECUTE/COOLDOWN 结束会回到 CONTINUOUS_LISTEN；false 时维持原 IDLE/LISTEN 流程。
     * 由 UI 主动开启/退出，C1/C2/游戏离开/生命周期关闭都会清除。
     */
    private val _continuousListening = MutableStateFlow(false)
    val continuousListening: StateFlow<Boolean> = _continuousListening.asStateFlow()
    fun isContinuousListening(): Boolean = _continuousListening.value

    private val _effects = MutableSharedFlow<SideEffect>(extraBufferCapacity = 128)
    val effects: SharedFlow<SideEffect> = _effects.asSharedFlow()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val lock = Any()
    private var timer: Job? = null
    private var pendingC1 = false
    private var c1ConfirmedOnce = false
    private var errorCount = 0

    fun currentState(): VoiceState = _state.value

    /**
     * 控制模式切换专用入口：只做状态迁移，不产生语音副作用。
     *
     * 背景：普通语音副作用由 AppViewModel 转发 ControlActionHandler 落地，但用户在游戏内时
     * Activity 可能已销毁、ViewModel 不再存活，副作用无人消费。模式切换必须真实启停采集/模型，
     * 因此由 AppContainer 在进程 scope 内显式执行，这里仅负责把机态切到正确的稳定态。
     */
    fun enterManualMode() = synchronized(lock) {
        timer?.cancel()
        _continuousListening.value = false
        c1ConfirmedOnce = true
        pendingC1 = false
        _state.value = VoiceState.MANUAL_SILENT
    }

    fun enterVoiceMode() = synchronized(lock) {
        errorCount = 0
        transition(VoiceState.LISTEN)
    }

    /**
     * 语音物理销毁：清 timer / pendingC1 / errorCount，只留下 DISABLED 空操作态。
     * 不 emit 任何 SideEffect，避免已关闭的语音链路被副作用重新拉起。
     */
    fun enterDisabled() = synchronized(lock) {
        timer?.cancel()
        timer = null
        _continuousListening.value = false
        pendingC1 = false
        errorCount = 0
        c1ConfirmedOnce = false
        _state.value = VoiceState.DISABLED
    }

    fun send(event: VoiceEvent) = synchronized(lock) {
        val current = _state.value
        // DISABLED 吸收一切事件（含 ManualResume / C4 自恢复）
        if (current == VoiceState.DISABLED) return
        if (current == VoiceState.MANUAL_SILENT &&
            event !is VoiceEvent.ManualResume && event !is VoiceEvent.ExitGame
        ) {
            return
        }

        // 模式开关在所有状态都生效（DISABLED/MANUAL_SILENT 已被上面的守卫吸收），
        // 避免用户在 EXECUTE/COOLDOWN 点「退出一直监听」时事件被状态 handler 丢弃。
        if (event is VoiceEvent.ContinuousListeningEnabled) {
            enableContinuousListening()
            return
        }
        if (event is VoiceEvent.ContinuousListeningDisabled) {
            disableContinuousListening()
            return
        }

        if (event is VoiceEvent.ExitConfirmed) {
            if (pendingC1) {
                pendingC1 = false
                performExitWake()
            }
            return
        }

        if (event is VoiceEvent.Error) {
            onError(event.cause)
            return
        }

        when (current) {
            VoiceState.IDLE -> handleIdle(event)
            VoiceState.LISTEN -> handleListen(event)
            VoiceState.VERIFY -> handleVerify(event)
            VoiceState.CMD_WINDOW -> handleWindow(event)
            VoiceState.CONTINUOUS_LISTEN -> handleContinuousListening(event)
            VoiceState.EXECUTE -> handleExecute(event)
            VoiceState.COOLDOWN -> handleCooldown(event)
            VoiceState.PAUSED -> handlePaused(event)
            VoiceState.RECOG_OFF -> handleRecogOff(event)
            VoiceState.MANUAL_SILENT -> handleManualSilent(event)
            VoiceState.ERROR -> handleErrorState(event)
            VoiceState.UNLOAD_WAKE, VoiceState.DISABLED -> Unit
        }
    }

    fun close() {
        timer?.cancel()
        scope.cancel()
    }

    // ---------------- 各状态迁移 ----------------

    private fun handleIdle(event: VoiceEvent) {
        when (event) {
            VoiceEvent.Start -> {
                errorCount = 0
                transition(
                    VoiceState.LISTEN,
                    SideEffect.LoadModels,
                    SideEffect.StartCapture,
                    SideEffect.Feedback(FeedbackType.INFO, "语音已开启 · 随时待命"),
                )
            }
            VoiceEvent.CoarseHit, VoiceEvent.FineHit -> transition(VoiceState.VERIFY)
            is VoiceEvent.WakeVerified -> openWindow()
            VoiceEvent.ManualResume -> transition(
                VoiceState.LISTEN, SideEffect.LoadModels, SideEffect.StartCapture,
            )
            VoiceEvent.ExitGame -> emit(SideEffect.StopCapture)
            else -> Unit
        }
    }

    private fun handleListen(event: VoiceEvent) {
        when (event) {
            VoiceEvent.CoarseHit, VoiceEvent.FineHit -> transition(VoiceState.VERIFY)
            is VoiceEvent.WakeVerified -> openWindow()
            VoiceEvent.WakeRejected -> emit(SideEffect.Telemetry("wake", "spk_reject"))
            VoiceEvent.SilenceTimeout -> toCooldown()
            is VoiceEvent.ControlDetected -> handleControl(event)
            is VoiceEvent.CommandDetected -> toExecute(event)
            VoiceEvent.Rejected -> emit(SideEffect.Feedback(FeedbackType.WARN, "未识别，请重试"))
            VoiceEvent.ExitGame -> {
                transition(VoiceState.IDLE, SideEffect.StopCapture)
            }
            VoiceEvent.ManualResume -> Unit
            else -> Unit
        }
    }

    private fun handleVerify(event: VoiceEvent) {
        when (event) {
            is VoiceEvent.WakeVerified -> openWindow()
            VoiceEvent.WakeRejected -> {
                emit(SideEffect.Telemetry("wake", "spk_reject"))
                transition(VoiceState.LISTEN)
            }
            VoiceEvent.CoarseHit, VoiceEvent.FineHit -> Unit
            is VoiceEvent.ControlDetected -> handleControl(event)
            VoiceEvent.ExitGame -> exitGame()
            else -> Unit
        }
    }

    private fun handleWindow(event: VoiceEvent) {
        when (event) {
            VoiceEvent.SilenceTimeout -> toCooldown()
            is VoiceEvent.ControlDetected -> handleControl(event)
            is VoiceEvent.CommandDetected -> toExecute(event)
            VoiceEvent.Rejected -> emit(SideEffect.Feedback(FeedbackType.WARN, "未识别，请再说一次"))
            VoiceEvent.CoarseHit, VoiceEvent.FineHit -> Unit
            VoiceEvent.ExitGame -> exitGame()
            else -> Unit
        }
    }

    /**
     * 一直监听态与 CMD_WINDOW 的区别：没有 3s 定时，不因一次空判决退出；
     * 每条指令/控制词仍走同一套执行与冷却，只有用户退出或 C1/C2 才离开。
     */
    private fun handleContinuousListening(event: VoiceEvent) {
        when (event) {
            is VoiceEvent.ControlDetected -> handleControl(event)
            is VoiceEvent.CommandDetected -> toExecute(event)
            VoiceEvent.Rejected -> emit(SideEffect.Telemetry("asr", "continuous_unknown"))
            is VoiceEvent.WakeVerified ->
                emit(SideEffect.Telemetry("wake", "continuous_ignored"))
            else -> Unit
        }
    }

    private fun handleExecute(event: VoiceEvent) {
        when (event) {
            VoiceEvent.ExecSucceeded -> {
                emit(SideEffect.Feedback(FeedbackType.SUCCESS, "执行成功"))
                toCooldown()
            }
            VoiceEvent.ExecFailed -> {
                emit(SideEffect.Feedback(FeedbackType.ERROR, "执行失败，已停止后续步骤"))
                toCooldown()
            }
            VoiceEvent.ExitGame -> exitGame()
            else -> Unit
        }
    }

    private fun handleCooldown(event: VoiceEvent) {
        when (event) {
            VoiceEvent.CooldownElapsed -> transition(
                if (_continuousListening.value) VoiceState.CONTINUOUS_LISTEN else VoiceState.IDLE,
            )
            VoiceEvent.ManualResume -> transition(
                if (_continuousListening.value) VoiceState.CONTINUOUS_LISTEN else VoiceState.LISTEN,
            )
            VoiceEvent.ExitGame -> exitGame()
            else -> Unit
        }
    }

    private fun handlePaused(event: VoiceEvent) {
        when (event) {
            VoiceEvent.PauseTimeout -> transition(
                if (_continuousListening.value) VoiceState.CONTINUOUS_LISTEN else VoiceState.LISTEN,
                SideEffect.Feedback(FeedbackType.INFO, "已自动恢复识别"),
            )
            is VoiceEvent.ControlDetected -> handleControl(event)
            VoiceEvent.ManualResume -> transition(
                if (_continuousListening.value) VoiceState.CONTINUOUS_LISTEN else VoiceState.LISTEN,
                SideEffect.Feedback(FeedbackType.INFO, "已手动恢复识别"),
            )
            VoiceEvent.ExitGame -> exitGame()
            else -> Unit
        }
    }

    private fun handleRecogOff(event: VoiceEvent) {
        when (event) {
            VoiceEvent.CoarseHit, VoiceEvent.FineHit -> transition(VoiceState.VERIFY)
            is VoiceEvent.WakeVerified -> {
                transition(
                    VoiceState.CMD_WINDOW,
                    SideEffect.Feedback(FeedbackType.WARN, "识别已关闭，请说「恢复语音」"),
                )
            }
            is VoiceEvent.ControlDetected -> handleControl(event)
            VoiceEvent.ManualResume -> transition(VoiceState.LISTEN)
            VoiceEvent.ExitGame -> exitGame()
            else -> Unit
        }
    }

    private fun handleManualSilent(event: VoiceEvent) {
        when (event) {
            VoiceEvent.ManualResume -> transition(
                VoiceState.LISTEN,
                SideEffect.LoadModels,
                SideEffect.StartCapture,
                SideEffect.Feedback(FeedbackType.SUCCESS, "已手动恢复语音"),
            )
            VoiceEvent.ExitGame -> transition(VoiceState.IDLE)
            else -> Unit
        }
    }

    private fun handleErrorState(event: VoiceEvent) {
        when (event) {
            VoiceEvent.ManualResume, VoiceEvent.Start -> {
                errorCount = 0
                transition(
                    VoiceState.LISTEN,
                    SideEffect.LoadModels,
                    SideEffect.StartCapture,
                )
            }
            VoiceEvent.ExitGame -> exitGame()
            else -> Unit
        }
    }

    // ---------------- 控制词 / 公共动作 ----------------

    private fun handleControl(event: VoiceEvent.ControlDetected) {
        when (event.word) {
            ControlWord.C0_NONE -> Unit
            ControlWord.C1_EXIT_WAKE -> {
                if (config.controlWords.c1ConfirmOnFirst && !c1ConfirmedOnce && !pendingC1) {
                    pendingC1 = true
                    emit(SideEffect.RequestConfirmExit)
                } else {
                    pendingC1 = false
                    performExitWake()
                }
            }
            ControlWord.C2_EXIT_RECOG -> {
                emit(SideEffect.Telemetry("control", "C2_exit_recog"))
                // C2 是「退出识别」：持续监听必须先关掉，否则冷却后会重新进入 CONTINUOUS_LISTEN。
                _continuousListening.value = false
                transition(
                    VoiceState.RECOG_OFF,
                    SideEffect.Feedback(FeedbackType.WARN, "识别已关闭 · 唤醒仍开启"),
                )
            }
            ControlWord.C3_PAUSE -> {
                emit(SideEffect.Telemetry("control", "C3_pause"))
                transition(
                    VoiceState.PAUSED,
                    SideEffect.Feedback(FeedbackType.INFO, "识别已暂停 · ${config.controlWords.c3TimeoutS}s 后自动恢复"),
                )
            }
            ControlWord.C4_RESUME -> {
                emit(SideEffect.Telemetry("control", "C4_resume"))
                transition(
                    if (_continuousListening.value) VoiceState.CONTINUOUS_LISTEN else VoiceState.LISTEN,
                    SideEffect.Feedback(FeedbackType.SUCCESS, "已恢复识别"),
                )
            }
        }
    }

    /** C1 真退出：卸载模型 + 停采集 + 仅手动恢复 */
    private fun performExitWake() {
        c1ConfirmedOnce = true
        _continuousListening.value = false
        emit(SideEffect.Telemetry("control", "C1_exit_wake"))
        transition(
            VoiceState.UNLOAD_WAKE,
            SideEffect.UnloadModels,
            SideEffect.StopCapture,
            SideEffect.Feedback(FeedbackType.WARN, "已退出：模型真实卸载，点悬浮球可恢复"),
        )
        transition(VoiceState.MANUAL_SILENT)
    }

    private fun openWindow() {
        // 持续监听下唤醒词不再打开 3s 窗；否则同一句指令可能被两个窗口重复消费。
        if (_continuousListening.value) {
            emit(SideEffect.Telemetry("wake", "continuous_ignored"))
            return
        }
        emit(SideEffect.Telemetry("wake", "wake_ok"))
        transition(VoiceState.CMD_WINDOW)
    }

    private fun toExecute(event: VoiceEvent.CommandDetected) {
        emit(SideEffect.Telemetry("command", "id_${event.result.commandId}"))
        transition(
            VoiceState.EXECUTE,
            SideEffect.Execute(event.result.commandId),
            SideEffect.Feedback(FeedbackType.INFO, "识别「${commandName(event.result.commandId)}」· 执行中"),
        )
    }

    private fun toCooldown() = transition(VoiceState.COOLDOWN)

    private fun enableContinuousListening() {
        if (_continuousListening.value) return
        _continuousListening.value = true
        emit(SideEffect.Telemetry("continuous", "enabled"))
        when (_state.value) {
            VoiceState.CONTINUOUS_LISTEN -> Unit
            // 正在执行/冷却/暂停：不打断当前流程，冷却或恢复后自动进入持续监听。
            VoiceState.EXECUTE, VoiceState.COOLDOWN, VoiceState.PAUSED ->
                emit(SideEffect.Feedback(FeedbackType.INFO, "一直监听已开启 · 当前流程后自动继续"))
            else -> transition(
                VoiceState.CONTINUOUS_LISTEN,
                SideEffect.Feedback(FeedbackType.INFO, "一直监听已开启 · 直接说指令词"),
            )
        }
    }

    private fun disableContinuousListening() {
        if (!_continuousListening.value) return
        _continuousListening.value = false
        emit(SideEffect.Telemetry("continuous", "disabled"))
        if (_state.value == VoiceState.CONTINUOUS_LISTEN) {
            transition(
                VoiceState.LISTEN,
                SideEffect.Feedback(FeedbackType.INFO, "已退出一直监听 · 恢复唤醒词监听"),
            )
        } else {
            emit(SideEffect.Feedback(FeedbackType.INFO, "已退出一直监听 · 当前流程后恢复唤醒词监听"))
        }
    }

    private fun exitGame() {
        _continuousListening.value = false
        transition(VoiceState.IDLE, SideEffect.StopCapture)
    }

    private fun onError(cause: Throwable) {
        errorCount += 1
        emit(SideEffect.Telemetry("error", cause.javaClass.simpleName))
        if (errorCount >= 3) {
            emit(SideEffect.Feedback(FeedbackType.ERROR, "连续异常，语音已关闭"))
            performExitWake()
        } else {
            transition(
                VoiceState.ERROR,
                SideEffect.Feedback(FeedbackType.ERROR, "发生异常：${cause.message ?: "未知错误"}"),
            )
        }
    }

    /** 指令名来自用户宏绑定（slot → phrase）；推理层/Demo/TFLite 不感知宏 */
    private fun commandName(id: Int): String = commandNameProvider(id)

    // ---------------- 基础工具 ----------------

    private fun transition(next: VoiceState, vararg effects: SideEffect) {
        timer?.cancel()
        _state.value = next
        effects.forEach { emit(it) }
        scheduleTimer(next)
    }

    private fun emit(effect: SideEffect) {
        _effects.tryEmit(effect)
    }

    private fun scheduleTimer(state: VoiceState) {
        timer = when (state) {
            VoiceState.CMD_WINDOW -> launchTimer((config.decode.cmdWindowS * 1000f).toLong()) {
                if (_state.value == VoiceState.CMD_WINDOW) send(VoiceEvent.SilenceTimeout)
            }
            VoiceState.COOLDOWN -> launchTimer((config.decode.cooldownS * 1000f).toLong()) {
                if (_state.value == VoiceState.COOLDOWN) send(VoiceEvent.CooldownElapsed)
            }
            VoiceState.PAUSED -> if (config.controlWords.c3AutoResume) {
                launchTimer(config.controlWords.c3TimeoutS * 1000L) {
                    if (_state.value == VoiceState.PAUSED) send(VoiceEvent.PauseTimeout)
                }
            } else null
            else -> null
        }
    }

    private fun launchTimer(delayMs: Long, block: () -> Unit): Job = scope.launch {
        delay(delayMs)
        block()
    }
}
