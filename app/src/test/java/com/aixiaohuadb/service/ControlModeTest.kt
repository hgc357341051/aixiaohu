package com.aixiaohuadb.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ControlModeTest {
    @Test
    fun `fromKey 识别三值模式`() {
        assertEquals(ControlMode.VOICE, ControlMode.fromKey("VOICE"))
        assertEquals(ControlMode.ACCESSIBILITY, ControlMode.fromKey("ACCESSIBILITY"))
        assertEquals(ControlMode.ADB, ControlMode.fromKey("ADB"))
    }

    @Test
    fun `旧 MANUAL 与非法值被拒绝`() {
        assertEquals(ControlMode.ACCESSIBILITY, ControlMode.fromKey(null))
        assertTrue(runCatching { ControlMode.fromKey("MANUAL") }.exceptionOrNull() != null)
        assertTrue(runCatching { ControlMode.fromKey("manual") }.exceptionOrNull() != null)
        assertTrue(runCatching { ControlMode.fromKey("") }.exceptionOrNull() != null)
        assertTrue(runCatching { ControlMode.fromKey("UNKNOWN") }.exceptionOrNull() != null)
        assertEquals(ControlMode.ACCESSIBILITY, ControlMode.DEFAULT)
    }

    @Test
    fun `标签与说明非空且区分模式`() {
        assertEquals("语音识别", ControlMode.VOICE.label)
        assertEquals("无障碍模式", ControlMode.ACCESSIBILITY.label)
        assertEquals("ADB 命令模式", ControlMode.ADB.label)
        assert(ControlMode.entries.all { it.description.isNotBlank() })
        assertEquals(3, ControlMode.entries.size)
    }
}
