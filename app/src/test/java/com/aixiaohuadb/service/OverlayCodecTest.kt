package com.aixiaohuadb.service

import com.aixiaohuadb.exec.ExecStep
import com.aixiaohuadb.exec.GesturePoint
import com.aixiaohuadb.exec.GesturePointer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OverlayCodecTest {

    @Test
    fun `widgets roundtrip preserves all fields`() {
        val list = listOf(
            OverlayWidget("macro:1001", macroId = 1001, label = "连招三", sizeDp = 40, alphaPercent = 60, fx = 0.05f, fy = 0.85f, enabled = false, locked = true),
            OverlayWidget("macro:1002", macroId = 1002, label = "名刀", sizeDp = 56, alphaPercent = 88, fx = 0.92f, fy = 0.28f, enabled = true, locked = false),
        )
        assertEquals(list, OverlayCodec.decodeWidgets(OverlayCodec.encodeWidgets(list)))
    }

    @Test
    fun `decode widgets rejects malformed records`() {
        assertTrue(runCatching {
            OverlayCodec.decodeWidgets("bad;;M1001|56|88|9200|2800|1|0:名刀")
        }.isFailure)
    }

    @Test
    fun `decode widgets clamps out of range values`() {
        val encoded = OverlayCodec.encodeWidgets(
            listOf(OverlayWidget("macro:1003", macroId = 1003, label = "吸血书", sizeDp = 200, alphaPercent = 5, fx = 1.7f, fy = -0.2f)),
        )
        val w = OverlayCodec.decodeWidgets(encoded).single()
        assertTrue(w.sizeDp in OverlayWidget.MIN_SIZE_DP..OverlayWidget.MAX_SIZE_DP)
        assertTrue(w.alphaPercent in OverlayWidget.MIN_ALPHA..OverlayWidget.MAX_ALPHA)
        assertTrue(w.fx in 0f..1f)
        assertTrue(w.fy in 0f..1f)
    }

    @Test
    fun `ball roundtrip`() {
        val cfg = BallConfig(sizeDp = 72, alphaPercent = 90, fx = 0.02f, fy = 0.09f, visible = false, locked = true)
        assertEquals(cfg, OverlayCodec.decodeBall(OverlayCodec.encodeBall(cfg)))
        assertTrue(runCatching { OverlayCodec.decodeBall("bad") }.isFailure)
    }

    @Test
    fun `macros roundtrip preserves tap swipe wait and delay`() {
        val macro = MacroConfig(
            macroId = 1001,
            name = "连招三",
            steps = listOf(
                ExecStep.Tap(900, 2100, delayAfterMs = 120L),
                ExecStep.Swipe(100, 200, 760, 1750, durationMs = 420, delayAfterMs = 80L),
                ExecStep.Wait(300L, delayAfterMs = 90L),
                ExecStep.Tap(760, 1750),
                ExecStep.Verify("ignored"),
            ),
            createdAt = 123L,
        )
        val decoded = OverlayCodec.decodeMacros(OverlayCodec.encodeMacros(listOf(macro))).single()
        assertEquals(1001L, decoded.macroId)
        assertEquals("连招三", decoded.name)
        assertEquals(
            listOf(
                ExecStep.Tap(900, 2100, delayAfterMs = 120L),
                ExecStep.Swipe(100, 200, 760, 1750, durationMs = 420, delayAfterMs = 80L),
                ExecStep.Wait(300L, delayAfterMs = 90L),
                ExecStep.Tap(760, 1750),
            ),
            decoded.steps,
        )
    }

    @Test
    fun `macros roundtrip preserves enabled flag and step delay only`() {
        val macro = MacroConfig(
            macroId = 3003,
            name = "映射",
            enabled = false,
            steps = listOf(
                ExecStep.Tap(100, 200, delayAfterMs = 300L),
                ExecStep.Tap(300, 400, delayAfterMs = 500L),
            ),
            createdAt = 1L,
        )
        val encoded = OverlayCodec.encodeMacros(listOf(macro))
        // 旧格式每步带 key 字段；当前格式没有，也不能靠步骤携带按键映射。
        assertTrue(!encoded.contains("none") && !encoded.contains("vol_up"))
        val decoded = OverlayCodec.decodeMacros(encoded).single()
        assertEquals(false, decoded.enabled)
        assertEquals(macro.steps, decoded.steps)
    }

    @Test
    fun `multi gesture roundtrip preserves tracks`() {
        val gesture = ExecStep.MultiGesture(
            pointers = listOf(
                GesturePointer(listOf(GesturePoint(300, 400, 0L), GesturePoint(320, 430, 120L))),
                GesturePointer(listOf(GesturePoint(800, 900, 20L), GesturePoint(760, 880, 100L))),
            ),
            durationMs = 160,
            delayAfterMs = 240L,
            devicePath = "/dev/input/event5",
            panelMaxX = 1079,
            panelMaxY = 2339,
            rotation = 1,
        )
        val macro = MacroConfig(2002L, "双指", listOf(gesture), createdAt = 9L)
        val decoded = OverlayCodec.decodeMacros(OverlayCodec.encodeMacros(listOf(macro))).single()
        assertEquals(gesture, decoded.steps.single())
    }

    @Test
    fun `legacy two field tap is rejected`() {
        assertTrue(runCatching { OverlayCodec.decodeMacros("7|旧宏:900,2100~w300") }.isFailure)
    }

    @Test
    fun `legacy quick button format is rejected`() {
        val legacy = "0,56,88,9200,2800,1:名刀;13,40,60,500,8500,0:切换位置"
        assertTrue(runCatching { OverlayCodec.decodeWidgets(legacy) }.isFailure)
    }

    @Test
    fun `invalid boolean token is rejected`() {
        val bad = "M1001|56|88|9200|2800|2|0:名刀"
        assertTrue(runCatching { OverlayCodec.decodeWidgets(bad) }.isFailure)
    }

    @Test
    fun `sanitize label strips separators`() {
        assertEquals("名·刀", OverlayCodec.sanitizeLabel("名;刀"))
        assertEquals("切换：位置", OverlayCodec.sanitizeLabel("切换:位置"))
        assertEquals("a·b·c", OverlayCodec.sanitizeLabel("a|b~c"))
        assertEquals("按钮", OverlayCodec.sanitizeLabel("  "))
    }

    @Test
    fun `decode empty strings are empty`() {
        assertTrue(OverlayCodec.decodeWidgets("").isEmpty())
        assertTrue(OverlayCodec.decodeMacros("").isEmpty())
    }
}
