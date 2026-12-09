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
    fun arm_countdown_capture_review_transitions() = runBlocking {
        val controller = RecordStudioController(
            sessionFactory = { listener ->
                FakeCaptureSession(listener).also { fake = it }
            },
            countdownSeconds = 1,
        )

        controller.arm()
        assertEquals(RecordPhase.Arm, controller.phase.value)

        controller.startCountdown(scope)
        assertEquals(RecordPhase.Countdown, controller.phase.value)

        delay(1_100)
        assertEquals(RecordPhase.Capture, controller.phase.value)

        fake!!.recordStepForTest(MacroStep.Tap(x = 0.5f, y = 0.5f))
        controller.stopCapture()
        assertEquals(RecordPhase.Review, controller.phase.value)
        assertEquals(1, controller.draft.value.steps.size)

        val steps = controller.commit("测试宏", "测试短语")
        assertTrue(steps.isNotEmpty())
        assertEquals(RecordPhase.Arm, controller.phase.value)
    }

    @Test
    fun countdown_without_manual_arm_still_starts_capture() = runBlocking {
        val controller = RecordStudioController(
            sessionFactory = { listener ->
                FakeCaptureSession(listener).also { fake = it }
            },
            countdownSeconds = 1,
        )
        // 默认就在 Arm，直接倒计时（修「卡在 Countdown」）
        controller.startCountdown(scope)
        delay(1_100)
        assertEquals(RecordPhase.Capture, controller.phase.value)
        fake!!.recordStepForTest(MacroStep.Tap(x = 0.2f, y = 0.3f))
        controller.stopCapture()
        assertEquals(1, controller.draft.value.steps.size)
    }
}
