package com.aixiaohuadb.voice.session

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

sealed class VoiceSideEffect {
    data class ExecuteMacro(val macroId: Long, val phrase: String) : VoiceSideEffect()
    data object LoadAsr : VoiceSideEffect()
    data object UnloadAsr : VoiceSideEffect()
    data object StartCapture : VoiceSideEffect()
    data object StopCapture : VoiceSideEffect()
}

/**
 * 语音会话状态机：副作用仅描述意图，由 [com.aixiaohuadb.voice.VoiceCoordinator] 执行。
 */
class VoiceSessionMachine(
    @Suppress("unused")
    private val scope: CoroutineScope,
) {
    private val mutex = Mutex()

    private val _state = MutableStateFlow(VoiceSessionState.Off)
    val state: StateFlow<VoiceSessionState> = _state.asStateFlow()

    private val _effects = MutableSharedFlow<VoiceSideEffect>(extraBufferCapacity = 32)
    val effects: SharedFlow<VoiceSideEffect> = _effects.asSharedFlow()

    /** 暂停或进入执行前保存，便于恢复。 */
    private var suspendedState: VoiceSessionState? = null

    suspend fun enterReady() = mutex.withLock {
        if (_state.value != VoiceSessionState.Off) return@withLock
        _state.value = VoiceSessionState.IdleReady
        _effects.emit(VoiceSideEffect.LoadAsr)
    }

    suspend fun send(event: VoiceSessionEvent) = mutex.withLock {
        dispatch(event)
    }

    private suspend fun dispatch(event: VoiceSessionEvent) {
        when (event) {
            VoiceSessionEvent.OpenListenWindow -> onOpenListenWindow()
            VoiceSessionEvent.EnableContinuous -> onEnableContinuous()
            VoiceSessionEvent.DisableContinuous -> onDisableContinuous()
            VoiceSessionEvent.Pause,
            VoiceSessionEvent.ControlPause,
            -> onPause()
            VoiceSessionEvent.Resume,
            VoiceSessionEvent.ControlResume,
            -> onResume()
            VoiceSessionEvent.ExitVoice,
            VoiceSessionEvent.ControlExit,
            -> onExitVoice()
            is VoiceSessionEvent.MacroHit -> onMacroHit(event)
            VoiceSessionEvent.ExecFinished,
            is VoiceSessionEvent.ExecFailed,
            -> onExecComplete()
        }
    }

    private suspend fun onOpenListenWindow() {
        if (_state.value != VoiceSessionState.IdleReady) return
        _state.value = VoiceSessionState.ListeningWindow
        _effects.emit(VoiceSideEffect.StartCapture)
    }

    private suspend fun onEnableContinuous() {
        when (_state.value) {
            VoiceSessionState.IdleReady -> {
                _state.value = VoiceSessionState.Continuous
                _effects.emit(VoiceSideEffect.StartCapture)
            }
            VoiceSessionState.ListeningWindow -> {
                _state.value = VoiceSessionState.Continuous
            }
            else -> Unit
        }
    }

    private suspend fun onDisableContinuous() {
        if (_state.value != VoiceSessionState.Continuous) return
        _state.value = VoiceSessionState.IdleReady
        _effects.emit(VoiceSideEffect.StopCapture)
    }

    private fun onPause() {
        when (val current = _state.value) {
            VoiceSessionState.ListeningWindow,
            VoiceSessionState.Continuous,
            VoiceSessionState.IdleReady,
            -> {
                suspendedState = current
                _state.value = VoiceSessionState.Paused
            }
            else -> Unit
        }
    }

    private fun onResume() {
        if (_state.value != VoiceSessionState.Paused) return
        val target = suspendedState ?: VoiceSessionState.IdleReady
        suspendedState = null
        _state.value = target
    }

    private suspend fun onExitVoice() {
        if (_state.value == VoiceSessionState.Off) return
        suspendedState = null
        _state.value = VoiceSessionState.Off
        _effects.emit(VoiceSideEffect.UnloadAsr)
        _effects.emit(VoiceSideEffect.StopCapture)
    }

    private suspend fun onMacroHit(event: VoiceSessionEvent.MacroHit) {
        when (val current = _state.value) {
            VoiceSessionState.ListeningWindow,
            VoiceSessionState.Continuous,
            -> {
                suspendedState = current
                _state.value = VoiceSessionState.Executing
                _effects.emit(VoiceSideEffect.ExecuteMacro(event.macroId, event.phrase))
            }
            else -> Unit
        }
    }

    private fun onExecComplete() {
        if (_state.value != VoiceSessionState.Executing) return
        val target = suspendedState ?: VoiceSessionState.IdleReady
        suspendedState = null
        _state.value = target
    }
}