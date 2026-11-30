package com.aixiaohuadb.service.recorder

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 录制重复步骤回归：UP 与 CANCEL 连续到达时只允许一次入账。 */
class GestureOnceTest {
    @Test
    fun `一次手势只消费一次 下一次按下才重置`() {
        val guard = GestureOnce()
        guard.reset()

        assertTrue(guard.consume())
        assertFalse(guard.consume())
        assertFalse(guard.consume())

        guard.reset()
        assertTrue(guard.consume())
    }
}
