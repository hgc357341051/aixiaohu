package com.aixiaohuadb.link

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * M2 预留：Shizuku 特权输入。
 *
 * 当前仅探测 Shizuku 运行时类是否存在；[isAvailable] 在完整绑定实现前恒为 false。
 */
class ShizukuPrivilegedInput : PrivilegedInput {
    private val shizukuPresent = runCatching {
        Class.forName("rikka.shizuku.Shizuku")
        true
    }.getOrDefault(false)

    private val _available = MutableStateFlow(false)
    override val isAvailable: StateFlow<Boolean> = _available.asStateFlow()

    override suspend fun tap(x: Int, y: Int): Result<Unit> = unavailable()

    override suspend fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Int): Result<Unit> =
        unavailable()

    override suspend fun key(keyCode: Int): Result<Unit> = unavailable()

    override fun start() {
        if (!shizukuPresent) {
            _available.value = false
        }
    }

    override fun stop() {
        _available.value = false
    }

    private fun unavailable(): Result<Unit> =
        Result.failure(
            IllegalStateException(
                if (shizukuPresent) {
                    "Shizuku 已安装，特权注入尚未接入（M2）"
                } else {
                    "未检测到 Shizuku"
                },
            ),
        )
}