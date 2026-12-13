package com.aixiaohuadb.playback

/** 回放策略：驱动 [com.aixiaohuadb.exec.ExecutorChain] 顺序，不再经死代码 PlaybackRouter。 */
enum class PlaybackPolicy {
    Auto,
    AccessibilityOnly,
    PrivilegedOnly,
}
