package com.aixiaohuadb.voice.session

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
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
 * 语音会话状态机（产品面）：副作用仅描述意图，由 [com.aixiaohuadb.voice.VoiceCoordinator] 执行。
 * 识别管线听窗由本机态映射为 [com.aixiaohuadb.voice.RecognitionListenMode]，不再双写遗留 VoiceStateMachine。
 */
class VoiceSessionMachine(
    private val scope: CoroutineScope,
    /** 单次「开听」窗长；≤0 表示不自动超时。默认对齐 DecodeConfig.cmdWindowS=3s。 */
    private val listenWindowMs: () -> Long = { 3_000L },
) {
    private val mutex = Mutex()

    private val _state = MutableStateFlow(VoiceSessionState.Off)
    val state: StateFlow<VoiceSessionState> = _state.asStateFlow()

    private val _effects = MutableSharedFlow<VoiceSideEffect>(extraBufferCapacity = 32)
    val effects: SharedFlow<VoiceSideEffect> = _effects.asSharedFlow()

    /** 暂停或进入执行前保存，便于恢复。 */
    private var suspendedState: VoiceSessionState? = null

    private var listenWindowJob: Job? = null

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
        scheduleListenWindowTimeoutLocked()
    }

    private suspend fun onEnableContinuous() {
        cancelListenWindowTimeout()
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
        cancelListenWindowTimeout()
        _state.value = VoiceSessionState.IdleReady
        _effects.emit(VoiceSideEffect.StopCapture)
    }

    private fun onPause() {
        when (val current = _state.value) {
            VoiceSessionState.ListeningWindow,
            VoiceSessionState.Continuous,
            VoiceSessionState.IdleReady,
            -> {
                cancelListenWindowTimeout()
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
        if (target == VoiceSessionState.ListeningWindow) {
            scheduleListenWindowTimeoutLocked()
        }
    }

    private suspend fun onExitVoice() {
        if (_state.value == VoiceSessionState.Off) return
        cancelListenWindowTimeout()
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
                cancelListenWindowTimeout()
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
        if (target == VoiceSessionState.ListeningWindow) {
            scheduleListenWindowTimeoutLocked()
        }
    }

    private fun scheduleListenWindowTimeoutLocked() {
        cancelListenWindowTimeout()
        val ms = listenWindowMs().coerceAtLeast(0L)
        if (ms == 0L) return
        listenWindowJob = scope.launch {
            delay(ms)
            mutex.withLock {
                if (_state.value == VoiceSessionState.ListeningWindow) {
                    // 超时回待命；不停麦（生命周期仍 RUNNING），与旧 CMD_WINDOW→LISTEN 一致。
                    _state.value = VoiceSessionState.IdleReady
                }
            }
        }
    }

    private fun cancelListenWindowTimeout() {
        listenWindowJob?.cancel()
        listenWindowJob = null
    }
}
