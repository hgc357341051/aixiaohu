package com.aixiaohuadb.voice

import com.aixiaohuadb.machine.VoiceState
import com.aixiaohuadb.voice.session.VoiceSessionState

/**
 * 识别管线听窗模式：由产品面 [com.aixiaohuadb.voice.session.VoiceSessionMachine] 驱动。
 * Idle = 不喂 ASR；Window = 单次指令窗；Continuous = 持续听。
 */
enum class RecognitionListenMode {
    Idle,
    Window,
    Continuous,
}

/** 会话态 → 听窗模式；Executing/Paused/Off 等均不武装 ASR。 */
fun VoiceSessionState.toRecognitionListenMode(): RecognitionListenMode = when (this) {
    VoiceSessionState.ListeningWindow -> RecognitionListenMode.Window
    VoiceSessionState.Continuous -> RecognitionListenMode.Continuous
    else -> RecognitionListenMode.Idle
}

/**
 * 产品会话优先；仅当会话未听时，才回退遗留 [VoiceState]（CLASSIFIER 唤醒 / debug 注入）。
 * 首页开听/一直听不得再双写遗留机。
 */
fun effectiveRecognitionListenMode(
    session: VoiceSessionState,
    legacy: VoiceState,
): RecognitionListenMode {
    val fromSession = session.toRecognitionListenMode()
    if (fromSession != RecognitionListenMode.Idle) return fromSession
    return when (legacy) {
        VoiceState.CMD_WINDOW -> RecognitionListenMode.Window
        VoiceState.CONTINUOUS_LISTEN -> RecognitionListenMode.Continuous
        else -> RecognitionListenMode.Idle
    }
}
