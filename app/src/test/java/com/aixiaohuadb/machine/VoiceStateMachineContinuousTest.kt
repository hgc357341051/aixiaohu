package com.aixiaohuadb.machine

import com.aixiaohuadb.config.AppConfig
import com.aixiaohuadb.inference.api.ActionLabel
import com.aixiaohuadb.inference.api.CommandResult
import com.aixiaohuadb.inference.api.ControlWord
import com.aixiaohuadb.inference.api.ObjectLabel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 一直监听：执行/冷却后自动复归；退出监听后不再复归；C1/C2/关闭会清模式。 */
class VoiceStateMachineContinuousTest {

    private val collectorScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)

    @After
    fun tearDown() {
        collectorScope.cancel()
    }

    private fun testConfig(): AppConfig = AppConfig.DEFAULT.copy(
        decode = AppConfig.DEFAULT.decode.copy(cmdWindowS = 60f, cooldownS = 60f),
        controlWords = AppConfig.DEFAULT.controlWords.copy(c1ConfirmOnFirst = false),
    )

    private fun command(slot: Int = 0) = CommandResult(
        ActionLabel.A0_SWAP, ObjectLabel.E0_MINGDAO, slot, 0.95f,
    )

    @Test
    fun `开启一直监听后执行冷却完成会自动回到持续监听`() = runTest {
        val sm = VoiceStateMachine(testConfig())
        sm.send(VoiceEvent.Start)
        assertEquals(VoiceState.LISTEN, sm.currentState())

        sm.send(VoiceEvent.ContinuousListeningEnabled)
        assertEquals(VoiceState.CONTINUOUS_LISTEN, sm.currentState())
        assertTrue(sm.isContinuousListening())

        // 持续监听下唤醒词不再打开 3s 窗，避免同一句话被两个窗口重复消费。
        sm.send(VoiceEvent.WakeVerified(0.9f))
        assertEquals(VoiceState.CONTINUOUS_LISTEN, sm.currentState())

        sm.send(VoiceEvent.CommandDetected(command(), 0.9f))
        assertEquals(VoiceState.EXECUTE, sm.currentState())
        sm.send(VoiceEvent.ExecSucceeded)
        assertEquals(VoiceState.COOLDOWN, sm.currentState())
        sm.send(VoiceEvent.CooldownElapsed)
        assertEquals(VoiceState.CONTINUOUS_LISTEN, sm.currentState())
        sm.close()
    }

    @Test
    fun `退出一直监听只恢复唤醒词模式且冷却后不再复归`() = runTest {
        val sm = VoiceStateMachine(testConfig())
        sm.send(VoiceEvent.Start)
        sm.send(VoiceEvent.ContinuousListeningEnabled)
        assertEquals(VoiceState.CONTINUOUS_LISTEN, sm.currentState())

        sm.send(VoiceEvent.ContinuousListeningDisabled)
        assertEquals(VoiceState.LISTEN, sm.currentState())
        assertFalse(sm.isContinuousListening())

        sm.send(VoiceEvent.CommandDetected(command(), 0.9f))
        sm.send(VoiceEvent.ExecSucceeded)
        sm.send(VoiceEvent.CooldownElapsed)
        assertEquals(VoiceState.IDLE, sm.currentState())
        sm.close()
    }

    @Test
    fun `执行中退出一直监听不会被状态handler吞掉`() = runTest {
        val sm = VoiceStateMachine(testConfig())
        sm.send(VoiceEvent.Start)
        sm.send(VoiceEvent.ContinuousListeningEnabled)
        sm.send(VoiceEvent.CommandDetected(command(), 0.9f))
        assertEquals(VoiceState.EXECUTE, sm.currentState())

        sm.send(VoiceEvent.ContinuousListeningDisabled)
        assertFalse(sm.isContinuousListening())
        assertEquals(VoiceState.EXECUTE, sm.currentState())

        sm.send(VoiceEvent.ExecSucceeded)
        sm.send(VoiceEvent.CooldownElapsed)
        assertEquals(VoiceState.IDLE, sm.currentState())
        sm.close()
    }

    @Test
    fun `C1和C2真退出识别会清掉持续监听模式`() = runTest {
        val c1 = VoiceStateMachine(testConfig())
        c1.send(VoiceEvent.Start)
        c1.send(VoiceEvent.ContinuousListeningEnabled)
        c1.send(VoiceEvent.ControlDetected(ControlWord.C1_EXIT_WAKE, 0.95f))
        assertFalse(c1.isContinuousListening())
        assertEquals(VoiceState.MANUAL_SILENT, c1.currentState())
        c1.close()

        val c2 = VoiceStateMachine(testConfig())
        c2.send(VoiceEvent.Start)
        c2.send(VoiceEvent.ContinuousListeningEnabled)
        c2.send(VoiceEvent.ControlDetected(ControlWord.C2_EXIT_RECOG, 0.95f))
        assertFalse(c2.isContinuousListening())
        assertEquals(VoiceState.RECOG_OFF, c2.currentState())
        c2.close()
    }

    @Test
    fun `暂停超时后按持续监听模式恢复`() = runTest {
        val sm = VoiceStateMachine(testConfig())
        sm.send(VoiceEvent.Start)
        sm.send(VoiceEvent.ContinuousListeningEnabled)
        sm.send(VoiceEvent.ControlDetected(ControlWord.C3_PAUSE, 0.95f))
        assertEquals(VoiceState.PAUSED, sm.currentState())
        sm.send(VoiceEvent.PauseTimeout)
        assertEquals(VoiceState.CONTINUOUS_LISTEN, sm.currentState())

        sm.send(VoiceEvent.ContinuousListeningDisabled)
        sm.send(VoiceEvent.ControlDetected(ControlWord.C3_PAUSE, 0.95f))
        sm.send(VoiceEvent.PauseTimeout)
        assertEquals(VoiceState.LISTEN, sm.currentState())
        sm.close()
    }

    @Test
    fun `生命周期关闭后持续监听事件被吸收`() = runTest {
        val sm = VoiceStateMachine(testConfig())
        sm.send(VoiceEvent.Start)
        sm.send(VoiceEvent.ContinuousListeningEnabled)
        sm.enterDisabled()
        assertFalse(sm.isContinuousListening())

        sm.send(VoiceEvent.ContinuousListeningEnabled)
        assertFalse(sm.isContinuousListening())
        assertEquals(VoiceState.DISABLED, sm.currentState())
        sm.close()
    }
}
