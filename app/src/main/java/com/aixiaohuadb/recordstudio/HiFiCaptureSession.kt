package com.aixiaohuadb.recordstudio

import com.aixiaohuadb.domain.macro.MacroStep

/**
 * M4：高保真触摸录制（特权 getevent / 多指轨迹）。当前仅占位。
 */
interface HiFiCaptureSession {
    fun start(): Boolean
    fun pauseOrResume(): Boolean
    fun stop(): List<MacroStep>
    fun cancel()
}

class UnsupportedHiFiCapture : HiFiCaptureSession {
    override fun start(): Boolean = false
    override fun pauseOrResume(): Boolean = false
    override fun stop(): List<MacroStep> = emptyList()
    override fun cancel() = Unit
}
