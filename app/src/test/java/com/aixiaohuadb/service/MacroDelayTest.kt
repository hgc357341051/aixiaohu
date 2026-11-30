package com.aixiaohuadb.service

import com.aixiaohuadb.domain.macro.MacroCodec
import com.aixiaohuadb.domain.macro.MacroDocument
import com.aixiaohuadb.domain.macro.MacroStep
import com.aixiaohuadb.domain.macro.ScreenSpec
import com.aixiaohuadb.exec.MacroKeyTrigger
import com.aixiaohuadb.exec.MAX_DELAY_MS
import com.aixiaohuadb.exec.withKeyTrigger
import org.junit.Assert.assertEquals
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
    fun `key trigger stays on its own step after delay edit`() {
        val step = MacroStep.Tap(x = 0.2f, y = 0.3f).withKeyTrigger(MacroKeyTrigger.VOLUME_UP)
        val edited = step.withDelayMs(300L)
        assertEquals(MacroKeyTrigger.VOLUME_UP, edited.keyTrigger)
    }

    @Test
    fun `macro codec roundtrips per step delay and trigger`() {
        val doc = MacroDocument(
            id = "m1",
            name = "测试",
            createdAt = 0L,
            updatedAt = 0L,
            screen = ScreenSpec(1080, 2340, 0),
            steps = listOf(
                MacroStep.Tap(x = 0.2f, y = 0.3f, delayBeforeMs = 150L, keyTrigger = MacroKeyTrigger.VOLUME_DOWN),
                MacroStep.Wait(waitMs = 200L, keyTrigger = MacroKeyTrigger.DOUBLE_CLICK),
            ),
        )
        val decoded = MacroCodec.decode(MacroCodec.encode(doc))
        assertEquals(150L, decoded.steps[0].delayBeforeMs)
        assertEquals(MacroKeyTrigger.VOLUME_DOWN, decoded.steps[0].keyTrigger)
        assertEquals(MacroKeyTrigger.DOUBLE_CLICK, decoded.steps[1].keyTrigger)
    }

    @Test
    fun `unknown trigger is rejected`() {
        assertEquals(null, MacroKeyTrigger.fromStorageOrNull("bad"))
        assertEquals(null, MacroKeyTrigger.fromStorageOrNull(null))
        assertTrue(runCatching { MacroKeyTrigger.fromStorage("bad") }.exceptionOrNull() != null)
    }
}
