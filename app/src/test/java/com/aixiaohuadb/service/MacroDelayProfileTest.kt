package com.aixiaohuadb.service

import com.aixiaohuadb.exec.ExecStep
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MacroDelayProfileTest {

    @Test
    fun `keep mode preserves recorded delay`() {
        val profile = MacroDelayProfile(mode = MacroDelayMode.KEEP)
        assertEquals(1200L, profile.effectiveDelayMs(1200L))
    }

    @Test
    fun `unified and quick modes override recorded delay`() {
        val unified = MacroDelayProfile(mode = MacroDelayMode.UNIFIED, unifiedMs = 450L)
        val quick = MacroDelayProfile(mode = MacroDelayMode.QUICK, quickMs = 100L)
        assertEquals(450L, unified.effectiveDelayMs(1200L))
        assertEquals(100L, quick.effectiveDelayMs(1200L))
    }

    @Test
    fun `unified profile overrides every step interval but leaves wait steps alone`() {
        val steps = listOf(
            ExecStep.Tap(x = 100, y = 100, delayAfterMs = 900L),
            ExecStep.Tap(x = 200, y = 200, delayAfterMs = 40L),
            ExecStep.Wait(500L),
        )
        val applied = steps.withDelayProfile(
            MacroDelayProfile(mode = MacroDelayMode.UNIFIED, unifiedMs = 250L),
        )

        assertEquals(250L, (applied[0] as ExecStep.Tap).delayAfterMs)
        assertEquals(250L, (applied[1] as ExecStep.Tap).delayAfterMs)
        assertEquals(500L, (applied[2] as ExecStep.Wait).ms)
    }

    @Test
    fun `keep profile leaves step intervals untouched`() {
        val steps = listOf(ExecStep.Tap(x = 100, y = 100, delayAfterMs = 900L))
        val applied = steps.withDelayProfile(MacroDelayProfile(mode = MacroDelayMode.KEEP))
        assertEquals(steps, applied)
    }

    @Test
    fun `decimal seconds parse to milliseconds and clamp`() {
        assertEquals(0L, parseDelaySeconds("0"))
        assertEquals(120L, parseDelaySeconds("0.12"))
        assertEquals(1_500L, parseDelaySeconds("1.5"))
        assertEquals(60_000L, parseDelaySeconds("999"))
        assertNull(parseDelaySeconds("abc"))
        assertNull(parseDelaySeconds("-0.1"))
    }

    @Test
    fun `codec round trips and falls back on bad data`() {
        val profile = MacroDelayProfile(mode = MacroDelayMode.QUICK, quickMs = 500L)
        assertEquals(profile, MacroDelayProfileCodec.decode(MacroDelayProfileCodec.encode(profile)))
        assertEquals(MacroDelayProfile(), MacroDelayProfileCodec.decode("bad"))
        assertEquals(MacroDelayProfile(), MacroDelayProfileCodec.decode(null))
    }
}
