package com.aixiaohuadb.recordstudio

import android.content.Context
import com.aixiaohuadb.domain.macro.MacroStep
import com.aixiaohuadb.service.recorder.AccessibilityRecorder

/**
 * 标准录制会话。暂停 = 触摸透传且不记步。
 */
interface StandardCaptureSession {
    fun start(): Boolean
    fun pauseOrResume(): Boolean
    fun stop(): List<MacroStep>
    fun cancel()
    fun destroy()
}

interface CaptureListener {
    fun onStep(step: MacroStep)
    fun onTick(elapsedMs: Long, stepCount: Int)
    fun onFinishRequested()
    fun onCancelRequested()
    fun onError(message: String)
}

/**
 * 无障碍覆盖层真捕获：抬手记步并转发到手下游戏。
 */
class AccessibilityCaptureSession(
    context: Context,
    private val listener: CaptureListener,
) : StandardCaptureSession {
    private val appContext = context.applicationContext
    private var recorder: AccessibilityRecorder? = null

    override fun start(): Boolean {
        destroy()
        val next = AccessibilityRecorder(
            appContext,
            object : AccessibilityRecorder.Listener {
                override fun onStep(step: MacroStep) = listener.onStep(step)
                override fun onTick(elapsedMs: Long, stepCount: Int) =
                    listener.onTick(elapsedMs, stepCount)
                override fun onFinishRequested() = listener.onFinishRequested()
                override fun onCancelRequested() = listener.onCancelRequested()
                override fun onError(message: String) = listener.onError(message)
            },
        )
        if (!next.start()) {
            next.destroy()
            return false
        }
        recorder = next
        return true
    }

    override fun pauseOrResume(): Boolean = recorder?.togglePause() ?: false

    override fun stop(): List<MacroStep> {
        val steps = recorder?.stop().orEmpty()
        recorder?.destroy()
        recorder = null
        return steps
    }

    override fun cancel() {
        recorder?.cancel()
        recorder?.destroy()
        recorder = null
    }

    override fun destroy() {
        recorder?.destroy()
        recorder = null
    }
}

/** 单测用：内存记步，不碰系统窗口。 */
class FakeCaptureSession(
    private val listener: CaptureListener,
) : StandardCaptureSession {
    private val steps = mutableListOf<MacroStep>()
    private var running = false
    private var paused = false

    override fun start(): Boolean {
        steps.clear()
        running = true
        paused = false
        return true
    }

    override fun pauseOrResume(): Boolean {
        if (!running) return false
        paused = !paused
        return paused
    }

    override fun stop(): List<MacroStep> {
        running = false
        return steps.toList()
    }

    override fun cancel() {
        running = false
        steps.clear()
    }

    override fun destroy() {
        running = false
        steps.clear()
    }

    fun recordStepForTest(step: MacroStep) {
        if (!running || paused) return
        steps += step
        listener.onStep(step)
        listener.onTick(0L, steps.size)
    }
}
