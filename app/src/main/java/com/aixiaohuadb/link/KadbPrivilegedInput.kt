package com.aixiaohuadb.link

import com.aixiaohuadb.adb.AdbClient
import com.aixiaohuadb.adb.AdbPhase
import com.aixiaohuadb.adb.InputCommand
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** 通过已连接的内嵌 ADB 客户端下发 tap / swipe / key。 */
class KadbPrivilegedInput(
    private val adbClient: AdbClient,
    scope: CoroutineScope,
) : PrivilegedInput {
    private val _available = MutableStateFlow(adbClient.status.value.phase == AdbPhase.CONNECTED)
    override val isAvailable: StateFlow<Boolean> = _available.asStateFlow()

    init {
        scope.launch {
            adbClient.status.collect { status ->
                _available.value = status.phase == AdbPhase.CONNECTED
            }
        }
    }

    override suspend fun tap(x: Int, y: Int): Result<Unit> =
        execute(InputCommand.Tap(x, y))

    override suspend fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Int): Result<Unit> =
        execute(
            InputCommand.Swipe(
                fromX = x1,
                fromY = y1,
                toX = x2,
                toY = y2,
                durationMs = durationMs,
            ),
        )

    override suspend fun key(keyCode: Int): Result<Unit> =
        execute(InputCommand.KeyEvent(keyCode))

    override fun start() = Unit

    override fun stop() = Unit

    private suspend fun execute(command: InputCommand): Result<Unit> {
        if (!_available.value) {
            return Result.failure(IllegalStateException("ADB 未连接"))
        }
        val result = adbClient.execute(command)
        return if (result.ok) {
            Result.success(Unit)
        } else {
            Result.failure(IllegalStateException(result.message.ifBlank { "ADB 命令失败" }))
        }
    }
}