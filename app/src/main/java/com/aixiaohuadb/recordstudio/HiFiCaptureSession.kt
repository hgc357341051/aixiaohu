package com.aixiaohuadb.recordstudio

/**
 * M4：高保真触摸录制（特权 getevent / 多指轨迹）。当前仅占位。
 */
interface HiFiCaptureSession {
    val phase: RecordPhase
    fun start(onStep: (NormalizedStep) -> Unit)
    fun pause()
    fun resume()
    fun stop()
}

class UnsupportedHiFiCapture : HiFiCaptureSession {
    private var _phase: RecordPhase = RecordPhase.Arm
    override val phase: RecordPhase
        get() = _phase

    override fun start(onStep: (NormalizedStep) -> Unit) {
        _phase = RecordPhase.Capture
    }

    override fun pause() = Unit

    override fun resume() = Unit

    override fun stop() {
        _phase = RecordPhase.Review
    }
}