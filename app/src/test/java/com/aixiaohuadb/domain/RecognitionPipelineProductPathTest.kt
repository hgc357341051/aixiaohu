package com.aixiaohuadb.domain

import com.aixiaohuadb.config.AppConfig
import com.aixiaohuadb.config.RecognitionConfig
import com.aixiaohuadb.config.RecognitionSource
import com.aixiaohuadb.voice.toRecognitionListenMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * 产品路径默认与 Demo 唤醒门不可达约束（静态契约）。
 * 完整帧环路需仪器化；此处锁定配置真源，避免回归 CLASSIFIER 默认。
 */
class RecognitionPipelineProductPathTest {

    @Test
    fun `product default is VOSK not CLASSIFIER`() {
        assertEquals(RecognitionSource.VOSK, RecognitionConfig().source)
        assertEquals(RecognitionSource.VOSK, AppConfig.DEFAULT.recognition.source)
        assertNotEquals(RecognitionSource.CLASSIFIER, AppConfig.DEFAULT.recognition.source)
    }

    @Test
    fun `demo wake fine ceiling is below default tauFine`() {
        // DemoWakeDetector.detectFine 伪分上限 0.62；DecodeConfig.tauFine 默认 0.90。
        // 产品路径必须跳过该门，不能依赖抬高 Demo 分。
        val tauFine = AppConfig.DEFAULT.decode.tauFine
        val demoFineCeiling = 0.62f
        assertEquals(0.90f, tauFine, 0.001f)
        assert(demoFineCeiling < tauFine) {
            "Demo fine ceiling must stay unreachable vs tauFine so product skips wake gate"
        }
    }

    @Test
    fun `product listen arms from session not legacy dual-write`() {
        // 契约：开听/一直听只推进 VoiceSessionMachine；pipeline 读 RecognitionListenMode。
        // 会话 ListeningWindow/Continuous 即武装；无需 WakeVerified / ContinuousListeningEnabled。
        assertEquals(
            com.aixiaohuadb.voice.RecognitionListenMode.Window,
            com.aixiaohuadb.voice.session.VoiceSessionState.ListeningWindow
                .toRecognitionListenMode(),
        )
        assertEquals(
            com.aixiaohuadb.voice.RecognitionListenMode.Continuous,
            com.aixiaohuadb.voice.session.VoiceSessionState.Continuous
                .toRecognitionListenMode(),
        )
    }
}
