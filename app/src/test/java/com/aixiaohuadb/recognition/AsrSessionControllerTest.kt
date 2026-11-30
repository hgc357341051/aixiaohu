package com.aixiaohuadb.recognition

import com.aixiaohuadb.config.AsrConfig
import com.aixiaohuadb.config.RecognitionSource
import com.aixiaohuadb.inference.api.AsrBackend
import com.aixiaohuadb.inference.api.Delegate
import com.aixiaohuadb.inference.api.EngineInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private class FakeAsrBackend(
    private val endpointAt: Int = Int.MAX_VALUE,
    private val transcripts: MutableList<String> = mutableListOf(),
    private val startFails: Boolean = false,
    private val commitFails: Boolean = false,
) : AsrBackend {
    override val source = RecognitionSource.VOSK
    override val info = EngineInfo("fake", "1", Delegate.CPU)
    override var isLoaded: Boolean = true
    var active: Boolean = false
        private set
    var grammar: String? = null
    var frames = 0
    var cancelCount = 0
    var commitCount = 0

    override fun load(delegate: Delegate) = Result.success(Unit)
    override fun unload() { cancel() }
    override fun setDelegate(delegate: Delegate) = Unit

    override fun startSession(grammar: String): Result<Unit> {
        if (startFails) return Result.failure(IllegalStateException("start failed"))
        this.grammar = grammar
        frames = 0
        active = true
        return Result.success(Unit)
    }

    override fun acceptFrame(frame: FloatArray, sampleRate: Int): Boolean {
        frames++
        return frames >= endpointAt
    }

    override fun commit(): Result<String> {
        commitCount++
        active = false
        if (commitFails) return Result.failure(IllegalStateException("commit failed"))
        return Result.success(if (transcripts.isEmpty()) "" else transcripts.removeAt(0))
    }

    override fun cancel() {
        active = false
        cancelCount++
    }

    override fun isSessionActive(): Boolean = active
}

class AsrSessionControllerTest {
    private val config = AsrConfig(minUtteranceMs = 100, maxUtteranceMs = 1000)
    private val phrases = listOf(RecognitionPhrase(0, "换名刀"))
    private val frame = FloatArray(160)

    private fun controller(
        backend: AsrBackend,
        grammarProvider: () -> String = { "[\"换名刀\"]" },
    ) = AsrSessionController(
        backend = backend,
        configProvider = { config },
        contextProvider = { RecognitionContext(grammarProvider(), phrases) },
        resolver = IntentResolver { config },
    )

    @Test
    fun `endpoint after min utterance commits resolved intent`() {
        val backend = FakeAsrBackend(endpointAt = 10, transcripts = mutableListOf("换名刀"))
        val controller = controller(backend)

        repeat(9) { assertEquals(AsrStep.Idle, controller.step(frame, 16000)) }
        val step = controller.step(frame, 16000)

        assertTrue(step is AsrStep.Completed)
        assertEquals(0, ((step as AsrStep.Completed).intent as RecognitionIntent.Macro).slot)
        assertFalse(backend.isSessionActive())
        assertEquals(1, backend.commitCount)
    }

    @Test
    fun `empty final result is reported separately`() {
        val backend = FakeAsrBackend(endpointAt = 10)
        val controller = controller(backend)
        repeat(9) { assertEquals(AsrStep.Idle, controller.step(frame, 16000)) }
        assertEquals(AsrStep.Empty, controller.step(frame, 16000))
        assertFalse(backend.isSessionActive())
    }

    @Test
    fun `grammar change restarts session`() {
        var grammar = "[\"换名刀\"]"
        val backend = FakeAsrBackend()
        val controller = controller(backend) { grammar }

        controller.step(frame, 16000)
        grammar = "[\"换名刀\", \"换复活甲\"]"
        controller.step(frame, 16000)

        assertTrue(backend.isSessionActive())
        assertEquals(grammar, backend.grammar)
        assertTrue(backend.cancelCount >= 1)
    }

    @Test
    fun `failed start falls back to classifier`() {
        val controller = controller(FakeAsrBackend(startFails = true))
        assertEquals(AsrStep.Unavailable, controller.step(frame, 16000))
    }

    @Test
    fun `failed commit falls back to classifier`() {
        val controller = controller(FakeAsrBackend(endpointAt = 10, commitFails = true))
        repeat(9) { controller.step(frame, 16000) }
        assertEquals(AsrStep.Unavailable, controller.step(frame, 16000))
    }

    @Test
    fun `cancel is idempotent`() {
        val backend = FakeAsrBackend()
        val controller = controller(backend)
        controller.step(frame, 16000)
        controller.cancel()
        controller.cancel()
        assertFalse(backend.isSessionActive())
    }
}
