package com.aixiaohuadb.service.recorder

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 录制回灌回归：只吞掉"刚派发 + 坐标一致"的DOWN，真实点击必须放行。 */
class ForwardingGuardTest {
    @Test
    fun `转发引用计数结束后才失活 clear立即归零`() {
        val guard = ForwardingGuard()

        assertFalse(guard.isActive())
        guard.begin()
        guard.begin()
        assertTrue(guard.isActive())

        guard.end()
        assertTrue(guard.isActive())
        guard.end()
        assertFalse(guard.isActive())

        guard.begin()
        assertTrue(guard.isActive())
        guard.clear()
        assertFalse(guard.isActive())
        // clear 后飞行中的 end 不能把状态变成负数再影响下一次录制
        guard.end()
        assertFalse(guard.isActive())
    }

    @Test
    fun `时间窗内且坐标一致才判定为回灌`() {
        val guard = ForwardingGuard(echoWindowMs = 100L, coordTolerancePx = 5f)
        guard.begin()
        guard.noteFingerprints(
            listOf(GestureFingerprint(100f, 200f, 0L)),
            atMs = 1_000L,
        )

        assertTrue(guard.shouldSuppressEcho(104f, 203f, 1_050L))
        assertTrue(guard.shouldSuppressEcho(96f, 196f, 950L))
    }

    @Test
    fun `转发期间不同坐标的真实点击不能被吞`() {
        val guard = ForwardingGuard(echoWindowMs = 100L, coordTolerancePx = 5f)
        guard.begin()
        guard.noteFingerprints(
            listOf(GestureFingerprint(100f, 200f, 0L)),
            atMs = 1_000L,
        )

        assertFalse(guard.shouldSuppressEcho(500f, 200f, 1_050L))
        assertFalse(guard.shouldSuppressEcho(104f, 500f, 1_050L))
    }

    @Test
    fun `超出回灌时间窗后指纹失效`() {
        val guard = ForwardingGuard(echoWindowMs = 100L, coordTolerancePx = 5f)
        guard.begin()
        guard.noteFingerprints(
            listOf(GestureFingerprint(100f, 200f, 0L)),
            atMs = 1_000L,
        )

        assertFalse(guard.shouldSuppressEcho(100f, 200f, 1_200L))
        assertFalse(guard.shouldSuppressEcho(100f, 200f, 1_300L))
    }
}
