package com.aixiaohuadb.voice

import com.aixiaohuadb.voice.session.VoiceSessionMachine
import com.aixiaohuadb.voice.session.VoiceSessionState
import kotlinx.coroutines.flow.StateFlow

/**
 * 语音会话唯一门面（破坏性重构命名）。
 * 过渡期委托 [VoiceCoordinator] + [VoiceSessionMachine]；命中路径逐步迁到 phrase→macroId。
 */
class VoiceRuntime(
    private val coordinator: VoiceCoordinator,
    private val session: VoiceSessionMachine,
) {
    val state: StateFlow<VoiceSessionState> = session.state

    suspend fun enterReady() = coordinator.enterReady()
    suspend fun openListen() = coordinator.openListen()
    suspend fun enableContinuous() = coordinator.enableContinuous()
    suspend fun pause() = coordinator.pause()
    suspend fun exitVoice() = coordinator.exitVoice()
    fun start() = coordinator.start()
}
