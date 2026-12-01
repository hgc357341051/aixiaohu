package com.aixiaohuadb.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 录制链路的架构契约（P0 重构后）。
 *
 * 录制靠无障碍覆盖层接管触摸并转发，测试守住三条边界：
 * 1. 不得再出现截图标注冒充录制的入口；
 * 2. 录制覆盖层只能由 AccessibilityRecorder 创建；
 * 3. 转发必须切换 FLAG_NOT_TOUCHABLE，否则注入的手势会被自己的录制层吃掉。
 */
class NoGameTouchCaptureLayerTest {

    private fun moduleRoot(): File? {
        var dir = File(System.getProperty("user.dir") ?: ".")
        repeat(6) {
            if (File(dir, "src/main/java/com/aixiaohuadb/service/OverlayControlService.kt").isFile) return dir
            dir = dir.parentFile ?: return null
        }
        return null
    }

    private fun read(relative: String): String {
        val root = moduleRoot()
        assertTrue("未定位到 app 模块目录：${System.getProperty("user.dir")}", root != null)
        return File(root!!, relative).readText()
    }

    @Test
    fun `截图标注录制链路已移除`() {
        val service = read("src/main/java/com/aixiaohuadb/service/OverlayControlService.kt")
        val views = read("src/main/java/com/aixiaohuadb/service/OverlayViews.kt")

        listOf(
            "SnapshotCaptureActivity",
            "startSnapshotCapture",
            "refreshPendingCount",
            "createRecordBar",
            "updateRecordBar",
            "RecordBarCallbacks",
        ).forEach { symbol ->
            assertFalse("OverlayControlService 不应再出现 $symbol", service.contains(symbol))
        }

        listOf("createRecordBar", "updateRecordBar", "截屏标注", "已标 ").forEach { symbol ->
            assertFalse("OverlayViews 不应再出现 $symbol", views.contains(symbol))
        }
    }

    @Test
    fun `录制覆盖层只能由 AccessibilityRecorder 创建`() {
        val service = read("src/main/java/com/aixiaohuadb/service/OverlayControlService.kt")
        assertTrue("录制入口应使用 AccessibilityRecorder", service.contains("AccessibilityRecorder"))
        assertFalse(
            "服务不得自己创建全屏录制层",
            service.contains("WindowManager.LayoutParams.MATCH_PARENT,\n            WindowManager.LayoutParams.MATCH_PARENT"),
        )
    }

    @Test
    fun `录制转发必须临时关闭触摸以免吃掉注入手势`() {
        val recorder = read("src/main/java/com/aixiaohuadb/service/recorder/AccessibilityRecorder.kt")
        assertTrue("录制层必须是无障碍覆盖层", recorder.contains("TYPE_ACCESSIBILITY_OVERLAY"))
        assertTrue("转发期间必须切 NOT_TOUCHABLE", recorder.contains("FLAG_NOT_TOUCHABLE"))
        assertTrue("必须提供暂停透传", recorder.contains("fun togglePause()"))
    }

    @Test
    fun `回灌整条丢弃不得再转发也不得计步`() {
        val recorder = read("src/main/java/com/aixiaohuadb/service/recorder/AccessibilityRecorder.kt")
        assertTrue("回灌必须带标记流转到 handleGesture", recorder.contains("isEcho = isEchoGesture"))
        assertTrue("回灌判定后必须整条丢弃", recorder.contains("if (isEcho) return"))
        // handleGesture 的回灌分支只允许 return；转发只允许出现在真实手势分支末尾一次。
        assertEquals(1, recorder.split("forward(gesture)").size - 1)
        assertTrue("注入前必须等待窗口 flag 生效", recorder.contains("awaitLayout()"))
        assertTrue("begin/end 必须成对在协程锁内", recorder.contains("forwardMutex.withLock {\n                forwarding.begin()"))
    }

    @Test
    fun `宏回放默认走 ADB 而不是无障碍`() {
        val container = read("src/main/java/com/aixiaohuadb/di/AppContainer.kt")
        val adbIndex = container.indexOf("AdbInputExecutor(")
        val accessibilityIndex = container.indexOf("AccessibilityExecutor(")
        assertTrue("AppContainer 里应同时存在两条链路", adbIndex >= 0 && accessibilityIndex >= 0)
        assertTrue(
            "ADB 执行器必须排在无障碍之前：input 注入不会被游戏当成无障碍点击",
            adbIndex < accessibilityIndex,
        )
    }
}
