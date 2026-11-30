package com.aixiaohuadb.domain

import org.junit.Assert.assertEquals
import org.junit.Test

/** 主页面只关心低频运行时快照：高频识别分数变化不得触发主 UiState 重组。 */
class VoiceMetricsUiTest {
    @Test
    fun `高频分数变化不会改变主页面运行时快照`() {
        val first = VoiceMetrics(
            coarse = 0.1f, fine = 0.2f, asrScore = 0.3f, lastUpdateMs = 1L,
            audioCapturing = true, modelVersion = "demo +vosk-cn-small", adbConnected = true,
        )
        val second = first.copy(coarse = 0.9f, fine = 0.8f, asrScore = 0.7f, lastUpdateMs = 999L)
        assertEquals(first.runtimeSnapshot(), second.runtimeSnapshot())
    }

    @Test
    fun `低频运行时字段变化会改变主页面运行时快照`() {
        val first = VoiceMetrics(audioCapturing = true, adbConnected = false)
        val second = first.copy(audioCapturing = false, adbConnected = true)
        assertEquals(false, first.runtimeSnapshot() == second.runtimeSnapshot())
    }
}
