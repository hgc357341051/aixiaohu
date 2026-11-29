package com.aixiaohuadb.adb

import com.aixiaohuadb.service.ControlMode
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** JVM 环境走 AdbEndpointStore 内存兜底，不触碰 SharedPreferences */
private class EndpointTransport : AdbTransport {
    override val queuedCount: Int get() = 0
    override fun heartbeat(): Boolean = true
    override suspend fun reconnect(): Result<Unit> = Result.success(Unit)
    override fun pairedEndpoint(): AdbEndpoint? = AdbEndpoint("127.0.0.1", 5555)
    override fun cancelAll(reason: String) = Unit
    override fun disconnect() = Unit
    override suspend fun execute(command: InputCommand): CommandResult = CommandResult(true, "ok")
    override suspend fun executeRaw(req: RawShellRequest): CommandResult = CommandResult(true, "ok")
}

/** 进程重建恢复的守门测试：无意图/无端点不恢复，显式 stop 后不复活 */
@OptIn(ExperimentalCoroutinesApi::class, kotlin.ExperimentalStdlibApi::class)
class AdbKeepAliveRestoreTest {

    private fun TestScope.controller(
        mode: ControlMode = ControlMode.ADB,
        starter: Boolean = true,
    ) = AdbBridgeController(
        context = null,
        client = EndpointTransport(),
        scope = this,
        foregroundStarter = { _, _ -> starter },
        foregroundConfirmTimeoutMs = Long.MAX_VALUE,
        ioDispatcher = coroutineContext[CoroutineDispatcher] ?: Dispatchers.Default,
        modeProvider = { mode },
    )

    @Test
    fun `端点存储默认关闭且可清除`() {
        AdbEndpointStore.clear()
        assertFalse(AdbEndpointStore.desired())
        assertNull(AdbEndpointStore.load())

        AdbEndpointStore.saveConnected("127.0.0.1", 5555)
        assertTrue(AdbEndpointStore.desired())
        assertEquals(AdbEndpoint("127.0.0.1", 5555), AdbEndpointStore.load())

        AdbEndpointStore.clear()
        assertFalse(AdbEndpointStore.desired())
        assertNull(AdbEndpointStore.load())
    }

    @Test
    fun `无端点时即使有意图也不恢复`() = runTest {
        AdbEndpointStore.clear()
        AdbEndpointStore.setDesired(true)
        val controller = controller()
        assertFalse(controller.restoreAfterProcessDeath())
        assertFalse(controller.isActive())
        assertEquals(-1, controller.activeSessionId())
        AdbEndpointStore.clear()
    }

    @Test
    fun `无恢复意图时不复活`() = runTest {
        AdbEndpointStore.clear()
        AdbEndpointStore.saveConnected("127.0.0.1", 5555)
        AdbEndpointStore.setDesired(false)
        val controller = controller()
        assertFalse(controller.restoreAfterProcessDeath())
        assertFalse(controller.isActive())
        AdbEndpointStore.clear()
    }

    @Test
    fun `有意图且有端点时恢复并分配session`() = runTest {
        AdbEndpointStore.clear()
        AdbEndpointStore.saveConnected("127.0.0.1", 5555)
        val controller = controller()
        assertTrue(controller.restoreAfterProcessDeath())
        runCurrent()
        assertTrue(controller.isActive())
        assertTrue(controller.activeSessionId() > 0)
        controller.stop()
        AdbEndpointStore.clear()
    }

    @Test
    fun `显式stop后不得再恢复`() = runTest {
        AdbEndpointStore.clear()
        AdbEndpointStore.saveConnected("127.0.0.1", 5555)
        val controller = controller()
        controller.start()
        runCurrent()
        controller.stop()
        assertFalse(AdbEndpointStore.desired())
        assertFalse(controller.restoreAfterProcessDeath())
        assertFalse(controller.isActive())
        AdbEndpointStore.clear()
    }

    @Test
    fun `断开后不再自动回连`() = runTest {
        AdbEndpointStore.clear()
        AdbEndpointStore.saveConnected("127.0.0.1", 5555)
        val controller = controller()
        controller.start()
        runCurrent()
        assertTrue(controller.isActive())
        // 断开 = 退出 ADB 模式：desired 撤销、session 失效、端点被 forget
        controller.stop()
        assertFalse(AdbEndpointStore.desired())
        assertFalse(controller.isActive())
        assertEquals(-1, controller.activeSessionId())
        assertFalse(controller.restoreAfterProcessDeath())
        AdbEndpointStore.clear()
    }

    @Test
    fun `忘记端点后无持久化端点`() {
        AdbEndpointStore.clear()
        AdbEndpointStore.saveConnected("127.0.0.1", 5555)
        assertEquals(AdbEndpoint("127.0.0.1", 5555), AdbEndpointStore.load())
        AdbEndpointStore.clear()
        assertNull(AdbEndpointStore.load())
    }

    @Test
    fun `有意图有端点但非ADB模式不恢复`() = runTest {
        AdbEndpointStore.clear()
        AdbEndpointStore.saveConnected("127.0.0.1", 5555)
        val controller = controller(mode = ControlMode.ACCESSIBILITY)
        assertFalse(controller.restoreAfterProcessDeath())
        assertFalse(controller.isActive())
        AdbEndpointStore.clear()
    }

    @Test
    fun `ADB模式下有意图有端点恢复成功`() = runTest {
        AdbEndpointStore.clear()
        AdbEndpointStore.saveConnected("127.0.0.1", 5555)
        val controller = controller(mode = ControlMode.ADB)
        assertTrue(controller.restoreAfterProcessDeath())
        runCurrent()
        assertTrue(controller.isActive())
        controller.stop()
        AdbEndpointStore.clear()
    }

    @Test
    fun `前台启动失败时恢复返回false不误报成功`() = runTest {
        AdbEndpointStore.clear()
        AdbEndpointStore.saveConnected("127.0.0.1", 5555)
        // starter=false 模拟前台启动被拒：start() 内会 reportForegroundStartFailed 翻转 active=false
        val controller = controller(starter = false)
        assertFalse(controller.restoreAfterProcessDeath())
        assertFalse(controller.isActive())
        assertFalse(AdbEndpointStore.desired())
        AdbEndpointStore.clear()
    }
}
