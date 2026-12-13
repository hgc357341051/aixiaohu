package com.aixiaohuadb.voice

import com.aixiaohuadb.voice.session.VoiceSessionEvent
import com.aixiaohuadb.voice.session.VoiceSessionMachine
import com.aixiaohuadb.voice.session.VoiceSessionState
import com.aixiaohuadb.voice.session.VoiceSideEffect
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

class VoiceCoordinator(
    private val applicationScope: CoroutineScope,
    private val machine: VoiceSessionMachine,
    /** 返回 true 表示宏执行成功，驱动 ExecFinished；失败则 ExecFailed。 */
    private val onExecuteMacro: suspend (Long, String) -> Boolean,
    private val onLoadAsr: suspend () -> Result<Unit>,
    private val onUnloadAsr: () -> Unit,
    private val onStartCapture: () -> Unit,
    private val onStopCapture: () -> Unit,
) {
    val state: StateFlow<VoiceSessionState> = machine.state

    private var effectsJob: Job? = null

    fun start() {
        if (effectsJob != null) return
        effectsJob = applicationScope.launch {
            machine.effects.collect { effect ->
                when (effect) {
                    is VoiceSideEffect.ExecuteMacro -> {
                        val ok = runCatching {
                            onExecuteMacro(effect.macroId, effect.phrase)
                        }.getOrDefault(false)
                        // 另起协程回写状态，避免 SharedFlow 同步投递时与 send 持锁重入死锁。
                        launch {
                            if (ok) {
                                machine.send(VoiceSessionEvent.ExecFinished)
                            } else {
                                machine.send(VoiceSessionEvent.ExecFailed("执行失败"))
                            }
                        }
                    }
                    VoiceSideEffect.LoadAsr -> onLoadAsr()
                    VoiceSideEffect.UnloadAsr -> onUnloadAsr()
                    VoiceSideEffect.StartCapture -> onStartCapture()
                    VoiceSideEffect.StopCapture -> onStopCapture()
                }
            }
        }
    }

    suspend fun enterReady() = machine.enterReady()

    suspend fun exitVoice() = machine.send(VoiceSessionEvent.ExitVoice)

    suspend fun openListen() = machine.send(VoiceSessionEvent.OpenListenWindow)

    suspend fun enableContinuous() = machine.send(VoiceSessionEvent.EnableContinuous)

    suspend fun disableContinuous() = machine.send(VoiceSessionEvent.DisableContinuous)

    suspend fun pause() = machine.send(VoiceSessionEvent.Pause)

    suspend fun resume() = machine.send(VoiceSessionEvent.Resume)

    suspend fun onMacroHit(macroId: Long, phrase: String) =
        machine.send(VoiceSessionEvent.MacroHit(macroId, phrase))

    suspend fun onExecFinished() = machine.send(VoiceSessionEvent.ExecFinished)

    suspend fun onExecFailed(message: String) =
        machine.send(VoiceSessionEvent.ExecFailed(message))
}