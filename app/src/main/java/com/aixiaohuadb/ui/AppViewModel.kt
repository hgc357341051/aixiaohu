package com.aixiaohuadb.ui

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.aixiaohuadb.config.AppConfig
import com.aixiaohuadb.di.AppContainer
import com.aixiaohuadb.domain.VoiceRuntimeSnapshot
import com.aixiaohuadb.domain.runtimeSnapshot
import com.aixiaohuadb.inference.api.ActionLabel
import com.aixiaohuadb.inference.api.CommandResult
import com.aixiaohuadb.inference.api.ControlWord
import com.aixiaohuadb.inference.api.ObjectLabel
import com.aixiaohuadb.inference.demo.DemoInferenceFactory
import com.aixiaohuadb.machine.FeedbackType
import com.aixiaohuadb.machine.SideEffect
import com.aixiaohuadb.machine.VoiceEvent
import com.aixiaohuadb.machine.VoiceState
import com.aixiaohuadb.service.KeepAliveManager
import com.aixiaohuadb.voice.VoiceLifecycleState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class AppViewModel(private val container: AppContainer) : ViewModel() {
    data class UiState(
        val voiceState: VoiceState = VoiceState.IDLE,
        val config: AppConfig = AppConfig.DEFAULT,
        val logs: List<String> = emptyList(),
        val toast: String? = null,
        val showExitConfirm: Boolean = false,
        val isDemo: Boolean = true,
        /**
         * 只放低频运行时字段（麦克风/模型/ADB）。高频识别分数不再进入主 UiState，
         * 由调试页直接订阅 container.metrics，消除作战台等页面的无意义重组。
         */
        val runtime: VoiceRuntimeSnapshot = VoiceRuntimeSnapshot(),
        val voiceLifecycle: VoiceLifecycleState = VoiceLifecycleState.DISABLED,
        /**
         * 语音是否真正可用：以生命周期为准，而非持久开关或机态文案。
         * 只有 RUNNING/PAUSED 才是物理资源就绪、麦克风在工作；STOPPED/DISABLED 一律视为未开启。
         * 用于统一作战台文案/按钮/引擎徽标，消除「开关 ON 但作战台显示未开启」的割裂。
         */
        val voiceEffectivelyOn: Boolean = false,
        /** 持续监听（不用每次喊唤醒词/点 3s 指令窗）是否开启。 */
        val continuousListening: Boolean = false,
    )

    private val _ui = MutableStateFlow(
        UiState(
            config = container.config,
            isDemo = container.isDemoMode,
            runtime = container.metrics.value.runtimeSnapshot(),
            voiceLifecycle = container.voiceLifecycle.state.value,
            continuousListening = container.stateMachine.isContinuousListening(),
            voiceEffectivelyOn = run {
                val s = container.voiceLifecycle.state.value
                s == VoiceLifecycleState.RUNNING || s == VoiceLifecycleState.PAUSED
            },
        ),
    )
    val ui: StateFlow<UiState> = _ui.asStateFlow()

    private fun emitFeedback(type: com.aixiaohuadb.machine.FeedbackType, text: String) {
        container.feedbackDispatcher.dispatch(type, text) { hint ->
            _ui.update { it.copy(toast = hint) }
        }
    }

    private val handler = container.createActionHandler { type, text ->
        addLog("${type.name} $text")
        // 三个反馈开关的真实消费：TTS/震动/浮层提示由 feedbackDispatcher 按 config 分流。
        // 浮层提示（toast）是否显示也交给它决定，关闭 feedbackOverlay 后不再遮挡游戏 HUD。
        emitFeedback(type, text)
    }

    init {
        viewModelScope.launch {
            container.stateMachine.state.collect { state ->
                _ui.update { it.copy(voiceState = state) }
                container.refreshNotification()
            }
        }
        viewModelScope.launch {
            container.voiceLifecycle.state.collect { lifecycle ->
                _ui.update {
                    it.copy(
                        voiceLifecycle = lifecycle,
                        voiceEffectivelyOn = lifecycle == VoiceLifecycleState.RUNNING ||
                            lifecycle == VoiceLifecycleState.PAUSED,
                    )
                }
            }
        }
        viewModelScope.launch(Dispatchers.Default) {
            container.stateMachine.effects.collect { effect ->
                if (effect is SideEffect.RequestConfirmExit) {
                    _ui.update { it.copy(showExitConfirm = true) }
                }
                handler.handle(effect)
            }
        }
        viewModelScope.launch {
            container.settingsStore.configFlow.collect { config ->
                _ui.update { it.copy(config = config, isDemo = container.isDemoMode) }
            }
        }
        // 只把低频运行时快照合入主 UiState；高频判决分数由 DebugViewModel 直接订阅。
        viewModelScope.launch {
            container.metrics
                .map { it.runtimeSnapshot() }
                .distinctUntilChanged()
                .collect { runtime -> _ui.update { it.copy(runtime = runtime) } }
        }
        viewModelScope.launch {
            container.stateMachine.continuousListening.collect { enabled ->
                _ui.update { it.copy(continuousListening = enabled) }
            }
        }
    }

    fun openWindow() {
        // 语音只能由设置开关 / 悬浮窗语音模式显式启动；这里仅在已运行时打开指令窗。
        if (container.voiceLifecycle.state.value != VoiceLifecycleState.RUNNING) return
        container.stateMachine.send(VoiceEvent.WakeVerified(0.92f))
    }

    /** 一直监听：执行/冷却后自动回到直接听指令态，适合王者荣耀等长时间会话。 */
    fun startContinuousListening() {
        val lifecycle = container.voiceLifecycle.state.value
        if (lifecycle != VoiceLifecycleState.RUNNING && lifecycle != VoiceLifecycleState.PAUSED) return
        container.stateMachine.send(VoiceEvent.ContinuousListeningEnabled)
    }

    /** 退出一直监听：只回到唤醒词监听，不停麦克风、不卸载模型；彻底退出仍用 requestExit。 */
    fun exitContinuousListening() {
        container.stateMachine.send(VoiceEvent.ContinuousListeningDisabled)
    }

    fun pause() = container.stateMachine.send(VoiceEvent.ControlDetected(ControlWord.C3_PAUSE, 0.95f))

    fun resume() = container.stateMachine.send(VoiceEvent.ManualResume)

    fun requestExit() = container.stateMachine.send(VoiceEvent.ControlDetected(ControlWord.C1_EXIT_WAKE, 0.95f))

    fun control(word: ControlWord) = container.stateMachine.send(VoiceEvent.ControlDetected(word, 0.95f))

    fun confirmExit() {
        _ui.update { it.copy(showExitConfirm = false) }
        container.stateMachine.send(VoiceEvent.ExitConfirmed)
    }

    fun cancelExit() = _ui.update { it.copy(showExitConfirm = false) }

    fun runCommand(commandId: Int) {
        container.stateMachine.send(
            VoiceEvent.CommandDetected(resultForSlot(commandId), 0.95f),
        )
    }

    /** 手动面板 / 悬浮宏按钮：直接回放用户宏，不经过语音状态机 */
    fun runMacro(macroId: Long) = viewModelScope.launch {
        val result = container.executeMacro(macroId)
        addLog("MACRO $macroId ${if (result.success) "ok" else "fail"}: ${result.message}")
        // 手动回放也走统一反馈分发，确保关闭「悬浮窗反馈」后不再弹 toast 遮挡游戏。
        val type = if (result.success) com.aixiaohuadb.machine.FeedbackType.SUCCESS
        else com.aixiaohuadb.machine.FeedbackType.ERROR
        emitFeedback(type, if (result.success) "宏执行成功" else "宏执行失败：${result.message}")
    }

    /** 调试页：直接注入流程事件，便于验证 7 态与 C1–C4 */
    fun demoWake() {
        container.stateMachine.send(VoiceEvent.CoarseHit)
        container.stateMachine.send(VoiceEvent.FineHit)
        container.stateMachine.send(VoiceEvent.WakeVerified(0.92f))
    }

    fun demoReject() = container.stateMachine.send(VoiceEvent.WakeRejected)

    fun demoScores(coarse: Float?, fine: Float?, commandId: Int?, control: ControlWord?, speaker: Float?) {
        val factory = container.currentFactory
        if (factory is DemoInferenceFactory) {
            factory.wake.forcedCoarse = coarse
            factory.wake.forcedFine = fine
            factory.command.forcedCommandId = commandId
            factory.control.forcedControl = control
            factory.speaker.forcedSimilarity = speaker
            addLog("DEBUG 注入分数 coarse=$coarse fine=$fine cmd=$commandId ctrl=$control spk=$speaker")
        }
    }

    fun startServices(context: Context) {
        // 语音通知由 VoiceLifecycleController.enable() 按需拉起，这里只启动悬浮控制服务。
        // 统一走保活管理器：已运行不重复拉起，用户关闭总开关后不会复活。
        KeepAliveManager.sync()
    }

    fun dismissToast() = _ui.update { it.copy(toast = null) }

    fun toast(message: String) = _ui.update { it.copy(toast = message) }

    fun lastDemoFactory(): DemoInferenceFactory? = container.currentFactory as? DemoInferenceFactory

    /** 调试注入：commandId 只代表语音槽位，不再携带任何内置固定指令语义 */
    private fun resultForSlot(slot: Int): CommandResult = CommandResult(
        ActionLabel.A0_SWAP,
        ObjectLabel.OTHER,
        slot.coerceIn(0, 14),
        0.95f,
    )

    private fun addLog(line: String) {
        val time = SimpleDateFormat("HH:mm:ss", Locale.CHINA).format(Date())
        val stamped = "[$time] $line"
        _ui.update { it.copy(logs = (it.logs + stamped).takeLast(40)) }
    }
}

class AppViewModelFactory(private val container: AppContainer) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : androidx.lifecycle.ViewModel> create(modelClass: Class<T>): T {
        if (modelClass.isAssignableFrom(AppViewModel::class.java)) return AppViewModel(container) as T
        throw IllegalArgumentException("未知 ViewModel: ${modelClass.name}")
    }
}
