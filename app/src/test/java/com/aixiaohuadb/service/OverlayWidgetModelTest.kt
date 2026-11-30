package com.aixiaohuadb.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OverlayWidgetModelTest {

    @Test
    fun `nextMacroId starts at 1000 for empty list`() {
        assertEquals(1000L, nextMacroId(emptyList()))
    }

    @Test
    fun `nextMacroId increments from max`() {
        val macros = listOf(
            MacroConfig(1000, "a", emptyList()),
            MacroConfig(1003, "b", emptyList()),
        )
        assertEquals(1004L, nextMacroId(macros))
    }

    @Test
    fun `macro id space never collides with preset commands`() {
        val next = nextMacroId(emptyList())
        assertTrue(next >= MacroConfig.MACRO_ID_BASE)
        assertTrue(next !in 0..14)
    }

    @Test
    fun `widget id helpers parse correctly`() {
        assertEquals(13, OverlayWidget.commandIdOf("cmd:13"))
        assertEquals(1001L, OverlayWidget.macroIdOf("macro:1001"))
        assertEquals(null, OverlayWidget.commandIdOf("macro:1001"))
        assertEquals(null, OverlayWidget.macroIdOf("cmd:0"))
        assertEquals(null, OverlayWidget.commandIdOf("bad"))
    }

    @Test
    fun `clamp helpers bound values`() {
        assertEquals(36, clampSizeDp(10))
        assertEquals(96, clampSizeDp(999))
        assertEquals(40, clampAlpha(0))
        assertEquals(100, clampAlpha(150))
        assertEquals(0f, clampPos(-1f))
        assertEquals(1f, clampPos(2f))
    }

    @Test
    fun `toggle one widget visibility leaves others untouched`() {
        val a = OverlayWidget("macro:1001", WidgetKind.MACRO, macroId = 1001, label = "A", enabled = true)
        val b = OverlayWidget("macro:1002", WidgetKind.MACRO, macroId = 1002, label = "B", enabled = true)
        val c = OverlayWidget("macro:1003", WidgetKind.MACRO, macroId = 1003, label = "C", enabled = false)

        val result = listOf(a, b, c).withWidgetEnabled(b.id, false)

        assertEquals(listOf(a, b.copy(enabled = false), c), result)
        // 其他记录连引用都不变，证明开关互不影响
        assertTrue(result[0] === a)
        assertTrue(result[2] === c)
    }

    @Test
    fun `unknown widget id is a no-op`() {
        val widgets = listOf(
            OverlayWidget("macro:1001", WidgetKind.MACRO, macroId = 1001, label = "A", enabled = true),
        )
        assertEquals(widgets, widgets.withWidgetEnabled("macro:9999", false))
    }

    @Test
    fun `batch visibility is idempotent and preserves other fields`() {
        val widgets = listOf(
            OverlayWidget("macro:1001", WidgetKind.MACRO, macroId = 1001, label = "A", enabled = true, locked = true),
            OverlayWidget("macro:1002", WidgetKind.MACRO, macroId = 1002, label = "B", enabled = false, fx = 0.1f),
        )

        val hidden = widgets.withAllWidgetsEnabled(false)
        assertEquals(listOf(false, false), hidden.map { it.enabled })
        assertEquals(true, hidden[0].locked)
        assertEquals(0.1f, hidden[1].fx, 0.0001f)
        assertEquals(hidden, hidden.withAllWidgetsEnabled(false))

        val shown = hidden.withAllWidgetsEnabled(true)
        assertEquals(listOf(true, true), shown.map { it.enabled })
        assertEquals(widgets[0].locked, shown[0].locked)
        assertEquals(widgets[1].fx, shown[1].fx, 0.0001f)
    }
}
