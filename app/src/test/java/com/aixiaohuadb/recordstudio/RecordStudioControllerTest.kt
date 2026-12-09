package com.aixiaohuadb.recordstudio

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RecordStudioControllerTest {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)

    @After
    fun tearDown() {
        scope.cancel()
    }

    @Test
    fun arm_countdown_capture_review_transitions() = runBlocking {
        val stub = RecordingCaptureStub()
        val controller = RecordStudioController(sessionFactory = { stub })

        controller.arm()
        assertEquals(RecordPhase.Arm, controller.phase.value)

        controller.startCountdown(scope)
        assertEquals(RecordPhase.Countdown, controller.phase.value)

        delay(3_100)
        assertEquals(RecordPhase.Capture, controller.phase.value)

        stub.recordStepForTest(NormalizedStep.Tap(0.5f, 0.5f))
        controller.stopCapture()
        assertEquals(RecordPhase.Review, controller.phase.value)
        assertEquals(1, controller.draft.value.steps.size)

        val steps = controller.commit("测试宏", "测试短语")
        assertTrue(steps.isNotEmpty())
        assertEquals(RecordPhase.Arm, controller.phase.value)
    }
}