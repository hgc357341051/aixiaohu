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
}
