package com.aixiaohuadb.voice

import com.aixiaohuadb.machine.VoiceStateMachine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

private class CancelPipeline : VoicePipeline {
    var cancelCount = 0
    override fun start(scope: CoroutineScope) = Unit
    override fun stop() = Unit
    override fun reset() = Unit
    override fun cancelRecognitionSession() { cancelCount++ }
}

private class CancelSettings : VoiceSettings {
    override val voiceEnabledFlow = MutableStateFlow(false)
    override suspend fun setVoiceEnabled(value: Boolean) { voiceEnabledFlow.value = value }
}

private class CancelAudio : VoiceAudio {
    override var isCapturing: Boolean = false
    override fun start(): Boolean { isCapturing = true; return true }
    override fun stop() { isCapturing = false }
    override fun close() = Unit
    override fun dispose() = Unit
}

private class CancelModel : VoiceModelOwner {
    override fun loadAll() = Result.success(Unit)
    override fun unloadAll() = Unit
    override fun reset() = Unit
}

/** ASR 会话取消必须挂在 pause/disable 上，不能只依赖下一帧状态采样。 */
@OptIn(ExperimentalCoroutinesApi::class)
class VoicePipelineCancelTest {
    @Test
    fun `pause and disable cancel recognition session`() = runTest {
        val pipeline = CancelPipeline()
        val controller = VoiceLifecycleController(
            null, CancelSettings(), pipeline, CancelAudio(),
            VoiceStateMachine(), CancelModel(), this,
        )
        assertEquals(true, controller.enable(VoiceStartReason.SETTINGS_TOGGLE).isSuccess)

        controller.pause()
        assertEquals(1, pipeline.cancelCount)

        controller.disable(VoiceStopReason.SETTINGS_TOGGLE)
        assertEquals(2, pipeline.cancelCount)
        controller.close()
    }
}
