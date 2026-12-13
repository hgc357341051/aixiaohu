package com.aixiaohuadb.service

import com.aixiaohuadb.domain.macro.MacroCodec
import com.aixiaohuadb.domain.macro.MacroDocument
import com.aixiaohuadb.domain.macro.MacroStep
import com.aixiaohuadb.domain.macro.ScreenSpec
import com.aixiaohuadb.exec.MacroKeyBindings
import com.aixiaohuadb.exec.MacroKeyTrigger
import com.aixiaohuadb.exec.MAX_DELAY_MS
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MacroDelayTest {

    @Test
    fun `decimal seconds parse and clamp`() {
        assertEquals(0L, parseDelaySeconds("0"))
        assertEquals(120L, parseDelaySeconds("0.12"))
        assertEquals(1_500L, parseDelaySeconds("1.5"))
        assertEquals(MAX_DELAY_MS, parseDelaySeconds("999"))
        assertNull(parseDelaySeconds("abc"))
        assertNull(parseDelaySeconds("-0.1"))
    }

    @Test
    fun `per step delay is independent`() {
        val first = MacroStep.Tap(x = 0.2f, y = 0.3f, delayBeforeMs = 100L)
        val second = MacroStep.Tap(x = 0.4f, y = 0.5f, delayBeforeMs = 500L)

        val edited = first.withDelayMs(250L)

        assertEquals(250L, edited.delayBeforeMs)
        assertEquals(500L, second.delayBeforeMs)
        assertNotEquals(first, edited)
    }

    @Test
    fun `delay edit preserves step identity and coordinates`() {
        val step = MacroStep.Tap(id = "fixed", x = 0.2f, y = 0.3f)
        val edited = step.withDelayMs(300L)
        assertEquals("fixed", edited.id)
        assertEquals(300L, edited.delayBeforeMs)
        assertEquals(0.2f, (edited as MacroStep.Tap).x)
    }

    @Test
    fun `batch withDelayMsAll rewrites every step delay`() {
        val steps = listOf(
            MacroStep.Tap(id = "a", x = 0.1f, y = 0.2f, delayBeforeMs = 0L),
            MacroStep.Wait(id = "b", waitMs = 100L, delayBeforeMs = 50L),
            MacroStep.Swipe(
                id = "c",
                points = listOf(
                    com.aixiaohuadb.domain.macro.NormPoint(0.2f, 0.3f),
                    com.aixiaohuadb.domain.macro.NormPoint(0.8f, 0.3f),
                ),
                delayBeforeMs = 900L,
            ),
        )
        val rewritten = steps.withDelayMsAll(500L)
        assertEquals(listOf(500L, 500L, 500L), rewritten.map { it.delayBeforeMs })
        assertEquals("a", rewritten[0].id)
        assertEquals("b", rewritten[1].id)
        assertEquals(100L, (rewritten[1] as MacroStep.Wait).waitMs)
        assertEquals("c", rewritten[2].id)
    }

    @Test
    fun `macro codec roundtrips per step delay and enabled flag`() {
        val doc = MacroDocument(
            id = "m1",
            name = "测试",
            createdAt = 0L,
            updatedAt = 0L,
            enabled = false,
            screen = ScreenSpec(1080, 2340, 0),
            steps = listOf(
                MacroStep.Tap(x = 0.2f, y = 0.3f, delayBeforeMs = 150L),
                MacroStep.Wait(waitMs = 200L, delayBeforeMs = 80L),
            ),
        )
        val decoded = MacroCodec.decode(MacroCodec.encode(doc))
        assertEquals(doc, decoded)
        assertEquals(150L, decoded.steps[0].delayBeforeMs)
        assertEquals(80L, decoded.steps[1].delayBeforeMs)
        assertFalse(decoded.enabled)
    }

    @Test
    fun `macro codec rejects step level key field`() {
        val doc = MacroDocument(
            id = "m1",
            name = "测试",
            createdAt = 0L,
            updatedAt = 0L,
            screen = ScreenSpec(1080, 2340, 0),
            steps = listOf(MacroStep.Tap(x = 0.2f, y = 0.3f)),
        )
        val legacy = MacroCodec.encode(doc).replace("\"dur\"", "\"key\":\"none\",\"dur\"")
        assertTrue(runCatching { MacroCodec.decode(legacy) }.isFailure)
    }

    @Test
    fun `macro bindings are macro level and strictly decoded`() {
        val bindings = MacroKeyBindings.EMPTY
            .with(MacroKeyTrigger.VOLUME_UP, 1001L)
            .with(MacroKeyTrigger.DOUBLE_CLICK, 1002L)
        assertEquals(bindings, MacroKeyBindings.decode(bindings.encode()))
        assertEquals(1001L, bindings.target(MacroKeyTrigger.VOLUME_UP))
        assertNull(bindings.target(MacroKeyTrigger.VOLUME_DOWN))
        assertTrue(runCatching { MacroKeyBindings.decode("vol_up=1001;vol_up=1002") }.isFailure)
        assertTrue(runCatching { MacroKeyBindings.decode("none=1001") }.isFailure)
        assertTrue(runCatching { MacroKeyBindings.decode("vol_up=12") }.isFailure)
    }
}
