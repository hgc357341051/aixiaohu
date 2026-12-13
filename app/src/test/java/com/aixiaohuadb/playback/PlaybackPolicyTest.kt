package com.aixiaohuadb.playback

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * PlaybackRouter 已删除；策略枚举仍驱动 AppContainer → ExecutorChain 顺序。
 * 此处锁定枚举稳定，避免误把死路由类接回产品路径。
 */
class PlaybackPolicyTest {
    @Test
    fun entries_remain_auto_a11y_privileged() {
        assertEquals(
            listOf(
                PlaybackPolicy.Auto,
                PlaybackPolicy.AccessibilityOnly,
                PlaybackPolicy.PrivilegedOnly,
            ),
            PlaybackPolicy.entries.toList(),
        )
    }
}
