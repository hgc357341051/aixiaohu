package com.aixiaohuadb.voice

import com.aixiaohuadb.voice.session.VoiceSessionMachine
import com.aixiaohuadb.voice.session.VoiceSessionState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

/**
 * 验收：ASR 命中 → MacroHit → Executing → executeMacro → ExecFinished。
 */
class VoiceCoordinatorMacroHitTest {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)

    @After
    fun tearDown() {
        scope.cancel()
    }

    @Test
    fun `MacroHit drives Executing then executeMacro then ExecFinished`() = runTest {
        val machine = VoiceSessionMachine(this)
        val execCalls = AtomicInteger(0)
        var executedMacroId = -1L
        var executedPhrase = ""

        val coordinator = VoiceCoordinator(
            applicationScope = scope,
            machine = machine,
            onExecuteMacro = { macroId, phrase ->
                execCalls.incrementAndGet()
                executedMacroId = macroId
                executedPhrase = phrase
                true
            },
            onLoadAsr = { Result.success(Unit) },
            onUnloadAsr = {},
            onStartCapture = {},
            onStopCapture = {},
        )
        coordinator.start()

        coordinator.enterReady()
        coordinator.openListen()
        assertEquals(VoiceSessionState.ListeningWindow, machine.state.value)

        coordinator.onMacroHit(macroId = 7L, phrase = "开盾")
        // Effects collector → executeMacro → 另起协程 ExecFinished
        delay(50)

        assertEquals(1, execCalls.get())
        assertEquals(7L, executedMacroId)
        assertEquals("开盾", executedPhrase)
        assertEquals(VoiceSessionState.ListeningWindow, machine.state.value)
    }

    @Test
    fun `MacroHit execute failure returns to listen via ExecFailed`() = runTest {
        val machine = VoiceSessionMachine(this)
        val coordinator = VoiceCoordinator(
            applicationScope = scope,
            machine = machine,
            onExecuteMacro = { _, _ -> false },
            onLoadAsr = { Result.success(Unit) },
            onUnloadAsr = {},
            onStartCapture = {},
            onStopCapture = {},
        )
        coordinator.start()

        coordinator.enterReady()
        coordinator.enableContinuous()
        assertEquals(VoiceSessionState.Continuous, machine.state.value)

        coordinator.onMacroHit(1L, "回城")
        delay(50)

        assertEquals(VoiceSessionState.Continuous, machine.state.value)
    }

    @Test
    fun `default recognition source is VOSK`() {
        val config = com.aixiaohuadb.config.RecognitionConfig()
        assertEquals(com.aixiaohuadb.config.RecognitionSource.VOSK, config.source)
        assertEquals(
            com.aixiaohuadb.config.RecognitionSource.VOSK,
            com.aixiaohuadb.config.AppConfig.DEFAULT.recognition.source,
        )
        assertTrue(com.aixiaohuadb.config.AppConfig.DEFAULT.recognition.asr.mode.name.isNotEmpty())
    }
}
