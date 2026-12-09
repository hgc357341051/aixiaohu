package com.aixiaohuadb.voice.session

enum class VoiceSessionState {
    Off,
    IdleReady,
    ListeningWindow,
    Continuous,
    Executing,
    Paused,
}