package com.aixiaohuadb.service

import org.junit.Assert.assertEquals
import org.junit.Test

class OverlayGesturesTest {

    @Test
    fun `clamp keeps center position unchanged`() {
        val (x, y) = OverlayGestures.clampPosition(500, 800, 100, 100, 1080, 2340)
        assertEquals(500, x)
        assertEquals(800, y)
    }

    @Test
    fun `clamp right edge only when actually out of bounds`() {
        val (x, y) = OverlayGestures.clampPosition(1200, 400, 100, 100, 1080, 2340)
        assertEquals(980, x)
        assertEquals(400, y)
    }

    @Test
    fun `clamp keeps view inside screen`() {
        val (x, y) = OverlayGestures.clampPosition(-50, 5000, 100, 100, 1080, 2340)
        assertEquals(0, x)
        assertEquals(2240, y)
        val (x2, y2) = OverlayGestures.clampPosition(500, 500, 100, 100, 1080, 2340)
        assertEquals(500, x2)
        assertEquals(500, y2)
    }

    @Test
    fun `slop detection`() {
        assertEquals(true, OverlayGestures.exceededSlop(10f, 0f, 8f))
        assertEquals(false, OverlayGestures.exceededSlop(3f, 4f, 6f))
    }

    @Test
    fun `panel snap only near edges and keeps center position`() {
        // 宽度 200，屏宽 1080，maxX=880，margin=16，threshold=100
        assertEquals(16, OverlayGestures.snapPanelX(60, 200, 1080, 16, 100))
        assertEquals(864, OverlayGestures.snapPanelX(1000, 200, 1080, 16, 100))
        // 中间区域原样返回，不再"自动靠右"
        assertEquals(480, OverlayGestures.snapPanelX(480, 200, 1080, 16, 100))
    }

    @Test
    fun `panel content height ratio is clamped`() {
        assertEquals(500, OverlayGestures.panelContentMaxHeightPx(1000, 0.5f, 200))
        assertEquals(200, OverlayGestures.panelContentMaxHeightPx(100, 0.5f, 200))
    }
}
