package com.aixiaohuadb.service.recorder

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 录制回灌回归：转发期间到达的手势必须被忽略，结束后恢复接收。 */
class ForwardingGuardTest {
    @Test
    fun `转发期间屏蔽回灌手势 结束后恢复`() {
        val guard = ForwardingGuard()
        assertFalse(guard.isActive())

        guard.begin()
        assertTrue(guard.isActive())
        assertTrue(guard.isActive())

        guard.end()
        assertFalse(guard.isActive())

        guard.begin()
        assertTrue(guard.isActive())
        guard.end()
        assertFalse(guard.isActive())
    }
}
