package com.aixiaohuadb.recordstudio

/**
 * 标准录制会话。暂停期间触摸事件透传且不写入步骤列表。
 */
interface StandardCaptureSession {
    val phase: RecordPhase

    fun start(onStep: (NormalizedStep) -> Unit)

    /** 暂停：不再记录新手势，已有步骤保留。 */
    fun pause()

    fun resume()

    fun stop()
}

/**
 * 占位实现：仅维护内存中的阶段，不采集真实触摸。
 */
class RecordingCaptureStub : StandardCaptureSession {
    private var _phase: RecordPhase = RecordPhase.Arm
    override val phase: RecordPhase
        get() = _phase

    private var stepCallback: ((NormalizedStep) -> Unit)? = null

    override fun start(onStep: (NormalizedStep) -> Unit) {
        stepCallback = onStep
        _phase = RecordPhase.Capture
    }

    private var paused = false

    override fun pause() {
        if (_phase == RecordPhase.Capture) {
            paused = true
        }
    }

    override fun resume() {
        if (_phase == RecordPhase.Capture) {
            paused = false
        }
    }

    val isPaused: Boolean get() = paused

    override fun stop() {
        _phase = RecordPhase.Review
        stepCallback = null
    }

    /** 测试或后续实现用于模拟一步录入。 */
    internal fun recordStepForTest(step: NormalizedStep) {
        stepCallback?.invoke(step)
    }
}