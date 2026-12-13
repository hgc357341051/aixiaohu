package com.aixiaohuadb.voice.session

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class VoiceSessionMachineTest {

    private val collectorScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)

    @After
    fun tearDown() {
        collectorScope.cancel()
    }

    private fun collectEffects(
        machine: VoiceSessionMachine,
        sink: MutableList<VoiceSideEffect>,
    ) {
        collectorScope.launch(Dispatchers.Unconfined) {
            machine.effects.collect { sink += it }
        }
    }

    @Test
    fun `enterReady 后 openListen 进入监听窗并启动采集`() = runTest {
        val machine = VoiceSessionMachine(this, listenWindowMs = { 0L })
        val effects = mutableListOf<VoiceSideEffect>()
        collectEffects(machine, effects)

        machine.enterReady()
        assertEquals(VoiceSessionState.IdleReady, machine.state.value)
        assertTrue(effects.contains(VoiceSideEffect.LoadAsr))

        machine.send(VoiceSessionEvent.OpenListenWindow)
        assertEquals(VoiceSessionState.ListeningWindow, machine.state.value)
        assertTrue(effects.contains(VoiceSideEffect.StartCapture))
    }

    @Test
    fun `exitVoice 回到 Off 并卸载 ASR 停止采集`() = runTest {
        val machine = VoiceSessionMachine(this, listenWindowMs = { 0L })
        val effects = mutableListOf<VoiceSideEffect>()
        collectEffects(machine, effects)

        machine.enterReady()
        machine.send(VoiceSessionEvent.OpenListenWindow)
        effects.clear()

        machine.send(VoiceSessionEvent.ExitVoice)
        assertEquals(VoiceSessionState.Off, machine.state.value)
        assertEquals(
            listOf(VoiceSideEffect.UnloadAsr, VoiceSideEffect.StopCapture),
            effects,
        )
    }

    @Test
    fun `监听中可暂停并恢复到原状态`() = runTest {
        val machine = VoiceSessionMachine(this, listenWindowMs = { 0L })
        machine.enterReady()
        machine.send(VoiceSessionEvent.OpenListenWindow)

        machine.send(VoiceSessionEvent.Pause)
        assertEquals(VoiceSessionState.Paused, machine.state.value)

        machine.send(VoiceSessionEvent.Resume)
        assertEquals(VoiceSessionState.ListeningWindow, machine.state.value)
    }

    @Test
    fun `宏命中进入执行并在完成后回到监听窗`() = runTest {
        val machine = VoiceSessionMachine(this, listenWindowMs = { 0L })
        val effects = mutableListOf<VoiceSideEffect>()
        collectEffects(machine, effects)

        machine.enterReady()
        machine.send(VoiceSessionEvent.OpenListenWindow)
        effects.clear()

        machine.send(VoiceSessionEvent.MacroHit(macroId = 42L, phrase = "开盾"))
        assertEquals(VoiceSessionState.Executing, machine.state.value)
        assertEquals(
            listOf(VoiceSideEffect.ExecuteMacro(42L, "开盾")),
            effects,
        )

        machine.send(VoiceSessionEvent.ExecFinished)
        assertEquals(VoiceSessionState.ListeningWindow, machine.state.value)
    }

    @Test
    fun `听窗超时回 IdleReady 且不停麦副作用`() = runTest {
        val machine = VoiceSessionMachine(this, listenWindowMs = { 3_000L })
        val effects = mutableListOf<VoiceSideEffect>()
        collectEffects(machine, effects)

        machine.enterReady()
        machine.send(VoiceSessionEvent.OpenListenWindow)
        assertEquals(VoiceSessionState.ListeningWindow, machine.state.value)
        effects.clear()

        advanceTimeBy(3_000L)
        delay(1)

        assertEquals(VoiceSessionState.IdleReady, machine.state.value)
        assertTrue(effects.none { it is VoiceSideEffect.StopCapture })
    }

    @Test
    fun `一直听取消听窗超时`() = runTest {
        val machine = VoiceSessionMachine(this, listenWindowMs = { 3_000L })
        machine.enterReady()
        machine.send(VoiceSessionEvent.OpenListenWindow)
        machine.send(VoiceSessionEvent.EnableContinuous)
        assertEquals(VoiceSessionState.Continuous, machine.state.value)

        advanceTimeBy(5_000L)
        delay(1)

        assertEquals(VoiceSessionState.Continuous, machine.state.value)
    }
}