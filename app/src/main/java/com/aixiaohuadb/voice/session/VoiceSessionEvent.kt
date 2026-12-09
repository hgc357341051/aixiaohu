package com.aixiaohuadb.voice.session

sealed class VoiceSessionEvent {
    data object OpenListenWindow : VoiceSessionEvent()
    data object EnableContinuous : VoiceSessionEvent()
    data object DisableContinuous : VoiceSessionEvent()
    data object Pause : VoiceSessionEvent()
    data object Resume : VoiceSessionEvent()
    data object ExitVoice : VoiceSessionEvent()
    data class MacroHit(val macroId: Long, val phrase: String) : VoiceSessionEvent()
    data object ControlExit : VoiceSessionEvent()
    data object ControlPause : VoiceSessionEvent()
    data object ControlResume : VoiceSessionEvent()
    data object ExecFinished : VoiceSessionEvent()
    data class ExecFailed(val message: String) : VoiceSessionEvent()
}