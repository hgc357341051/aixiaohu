package com.aixiaohuadb.overlay

import com.aixiaohuadb.exec.ExecResult
import com.aixiaohuadb.exec.ExecStep
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RunDispatcherTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val gates = HashMap<Long, CompletableDeferred<Boolean>>()
    private val ran = java.util.Collections.synchronizedList(mutableListOf<Long>())

    private fun gate(id: Long) = synchronized(gates) { gates.getOrPut(id) { CompletableDeferred() } }

    private fun dispatcher(blocked: () -> String? = { null }) = RunDispatcher(
        scope = scope,
        runMacro = { id ->
            ran += id
            val ok = gate(id).await()
            ExecResult(ok, if (ok) "" else "boom")
        },
        blockedReason = blocked,
        comboOf = { id ->
            if (id == 1L) MacroCombo(1L, "换装", listOf(ComboItem(10L, 0L), ComboItem(11L, 0L))) else null
        },
    )

    private suspend fun waitUntil(cond: () -> Boolean) = withTimeout(3_000) {
        while (!cond()) kotlinx.coroutines.delay(10)
    }

    @After
    fun tearDown() {
        gates.values.forEach { it.complete(true) }
        scope.cancel()
    }

    @Test
    fun startsRunsAndClears() = runBlocking {
        val d = dispatcher()
        assertEquals(SubmitOutcome.Started, d.submit(RunRequest(PinTarget.Macro, 10L, "a")))
        waitUntil { d.running.value?.targetId == 10L }
        gate(10L).complete(true)
        waitUntil { d.running.value == null }
        assertEquals(listOf(10L), ran.toList())
    }

    @Test
    fun sameButtonAgainStops() = runBlocking {
        val d = dispatcher()
        d.submit(RunRequest(PinTarget.Macro, 10L, "a"))
        waitUntil { d.running.value != null }
        assertEquals(SubmitOutcome.Stopped, d.submit(RunRequest(PinTarget.Macro, 10L, "a")))
        assertNull(d.running.value)
        assertTrue(d.queued.value.isEmpty())
    }

    @Test
    fun otherButtonQueuesAndRunsAfter() = runBlocking {
        val d = dispatcher()
        d.submit(RunRequest(PinTarget.Macro, 10L, "a"))
        waitUntil { d.running.value != null }
        assertEquals(SubmitOutcome.Queued, d.submit(RunRequest(PinTarget.Macro, 11L, "b")))
        assertEquals(1, d.queued.value.size)
        gate(10L).complete(true)
        waitUntil { d.running.value?.targetId == 11L }
        gate(11L).complete(true)
        waitUntil { d.running.value == null }
        assertEquals(listOf(10L, 11L), ran.toList())
    }

    @Test
    fun queueIsCappedAtThree() = runBlocking {
        val d = dispatcher()
        d.submit(RunRequest(PinTarget.Macro, 1L + 100, "run"))
        waitUntil { d.running.value != null }
        assertEquals(SubmitOutcome.Queued, d.submit(RunRequest(PinTarget.Macro, 201L, "q1")))
        assertEquals(SubmitOutcome.Queued, d.submit(RunRequest(PinTarget.Macro, 202L, "q2")))
        assertEquals(SubmitOutcome.Queued, d.submit(RunRequest(PinTarget.Macro, 203L, "q3")))
        assertEquals(SubmitOutcome.QueueFull, d.submit(RunRequest(PinTarget.Macro, 204L, "q4")))
        assertEquals(SubmitOutcome.AlreadyQueued, d.submit(RunRequest(PinTarget.Macro, 201L, "q1")))
    }

    @Test
    fun failureClearsQueue() = runBlocking {
        val d = dispatcher()
        d.submit(RunRequest(PinTarget.Macro, 10L, "a"))
        waitUntil { d.running.value != null }
        d.submit(RunRequest(PinTarget.Macro, 11L, "b"))
        gate(10L).complete(false)
        waitUntil { d.running.value == null }
        assertTrue(d.queued.value.isEmpty())
        assertEquals(listOf(10L), ran.toList())
    }

    @Test
    fun comboRunsItemsInOrder() = runBlocking {
        val d = dispatcher()
        d.submit(RunRequest(PinTarget.Combo, 1L, "换装"))
        gate(10L).complete(true)
        gate(11L).complete(true)
        waitUntil { ran.size == 2 && d.running.value == null }
        assertEquals(listOf(10L, 11L), ran.toList())
    }

    @Test
    fun blockedWhileRecording() = runBlocking {
        val d = dispatcher(blocked = { "正在录制" })
        assertEquals(SubmitOutcome.Blocked, d.submit(RunRequest(PinTarget.Macro, 10L, "a")))
        assertTrue(ran.isEmpty())
    }
}

class PlaybackGateTest {
    @Test
    fun regionsCoverTapAndSwipeNormalized() {
        val regions = PlaybackGate.regionsOf(
            listOf(
                ExecStep.Tap(540, 1170),
                ExecStep.Swipe(0, 0, 1080, 2340),
            ),
        )
        assertEquals(2, regions.size)
        assertEquals(0.5f, regions[0].left, 0.001f)
        assertEquals(0.5f, regions[0].top, 0.001f)
        assertEquals(0f, regions[1].left, 0.001f)
        assertEquals(1f, regions[1].right, 0.001f)
    }

    @Test
    fun beginEndPublishesAndClears() {
        val token = PlaybackGate.begin(listOf(ExecStep.Tap(100, 100)))
        assertTrue(PlaybackGate.playing.value)
        assertEquals(1, PlaybackGate.regions.value.size)
        PlaybackGate.end(token)
        assertTrue(PlaybackGate.regions.value.isEmpty())
    }
}