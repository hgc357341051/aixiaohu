package com.aixiaohuadb.link

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

interface PrivilegedInput {
    val isAvailable: StateFlow<Boolean>
    suspend fun tap(x: Int, y: Int): Result<Unit>
    suspend fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Int): Result<Unit>
    suspend fun key(keyCode: Int): Result<Unit>
    fun start()
    fun stop()
}

class UnavailablePrivilegedInput : PrivilegedInput {
    private val _available = MutableStateFlow(false)
    override val isAvailable: StateFlow<Boolean> = _available.asStateFlow()

    override suspend fun tap(x: Int, y: Int): Result<Unit> =
        Result.failure(IllegalStateException("privileged input unavailable"))

    override suspend fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Int): Result<Unit> =
        Result.failure(IllegalStateException("privileged input unavailable"))

    override suspend fun key(keyCode: Int): Result<Unit> =
        Result.failure(IllegalStateException("privileged input unavailable"))

    override fun start() = Unit

    override fun stop() = Unit
}