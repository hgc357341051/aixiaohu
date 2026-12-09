package com.aixiaohuadb.recordstudio

import com.aixiaohuadb.domain.macro.MacroStep
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RecordStudioControllerTest {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private var fake: FakeCaptureSession? = null

    @After
    fun tearDown() {
        scope.cancel()
    }

    @Test
    fun start_countdown_capture_review_transitions() = runBlocking {
        val session = RecordSession(
            sessionFactory = { listener ->
                FakeCaptureSession(listener).also { fake = it }
            },
            countdownSeconds = 1,
        )

        assertTrue(session.start(scope))
        assertEquals(RecordPhase.Countdown, session.phase.value)

        delay(1_100)
        assertEquals(RecordPhase.Capture, session.phase.value)

        fake!!.recordStepForTest(MacroStep.Tap(x = 0.5f, y = 0.5f))
        session.stopCapture()
        assertEquals(RecordPhase.Review, session.phase.value)
        assertEquals(1, session.draft.value.steps.size)

        val steps = session.commit("测试宏", "测试短语")
        assertTrue(steps.isNotEmpty())
        assertEquals(1, session.lastCommittedSteps.size)
        assertEquals(RecordPhase.Arm, session.phase.value)
    }

    @Test
    fun busy_rejects_second_start() = runBlocking {
        val session = RecordSession(
            sessionFactory = { listener ->
                FakeCaptureSession(listener).also { fake = it }
            },
            countdownSeconds = 2,
        )
        assertTrue(session.start(scope))
        assertTrue(session.isBusy())
        assertFalse(session.start(scope))
        session.discard()
        assertFalse(session.isBusy())
    }
}
