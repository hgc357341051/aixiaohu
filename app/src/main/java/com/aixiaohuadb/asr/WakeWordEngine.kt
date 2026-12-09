package com.aixiaohuadb.asr

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

interface WakeWordEngine {
    val enabled: Boolean
    fun start()
    fun stop()
    val detections: SharedFlow<Unit>
}

/** M3 占位：唤醒词检测尚未接入。 */
class NoOpWakeWordEngine : WakeWordEngine {
    override val enabled: Boolean = false

    private val _detections = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    override val detections: SharedFlow<Unit> = _detections.asSharedFlow()

    override fun start() = Unit

    override fun stop() = Unit
}