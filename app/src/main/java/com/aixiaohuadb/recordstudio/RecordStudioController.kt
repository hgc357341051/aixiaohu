package com.aixiaohuadb.recordstudio

import com.aixiaohuadb.domain.macro.MacroAdapter
import com.aixiaohuadb.domain.macro.MacroStep
import com.aixiaohuadb.exec.ExecStep
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * 录制五段：预备 → 倒计时 → 采集 → 回看 → 提交。
 * 捕获由 [sessionFactory] 提供；默认生产路径接无障碍真捕获。
 */
class RecordStudioController(
    private val sessionFactory: (CaptureListener) -> StandardCaptureSession,
    private val countdownSeconds: Int = 3,
) {
    private val _draft = MutableStateFlow(RecordStudioDraft())
    val draft: StateFlow<RecordStudioDraft> = _draft.asStateFlow()

    val phase: StateFlow<RecordPhase>
        get() = _phase
    private val _phase = MutableStateFlow(RecordPhase.Arm)

    private var captureSession: StandardCaptureSession? = null
    private var countdownJob: Job? = null

    /** 采集结束（含胶囊「完成」）后把 App 拉回前台；由 UI 层注入。 */
    var bringToFrontHandler: (() -> Unit)? = null

    private val captureListener = object : CaptureListener {
        override fun onStep(step: MacroStep) {
            val cur = _draft.value
            if (cur.phase != RecordPhase.Capture || cur.paused) return
            _draft.value = cur.copy(steps = cur.steps + step)
        }

        override fun onTick(elapsedMs: Long, stepCount: Int) {
            val cur = _draft.value
            if (cur.phase != RecordPhase.Capture) return
            _draft.value = cur.copy(elapsedMs = elapsedMs)
        }

        override fun onFinishRequested() {
            stopCapture()
            bringToFrontHandler?.invoke()
        }

        override fun onCancelRequested() {
            discard()
            bringToFrontHandler?.invoke()
        }

        override fun onError(message: String) {
            captureSession?.destroy()
            captureSession = null
            setPhase(
                RecordStudioDraft(
                    phase = RecordPhase.Arm,
                    error = message,
                ),
            )
            bringToFrontHandler?.invoke()
        }
    }

    fun arm(screenW: Int = 0, screenH: Int = 0, rotation: Int = 0) {
        countdownJob?.cancel()
        captureSession?.destroy()
        captureSession = sessionFactory(captureListener)
        setPhase(
            RecordStudioDraft(
                phase = RecordPhase.Arm,
                screenW = screenW,
                screenH = screenH,
                rotation = rotation,
            ),
        )
    }

    /**
     * 从预备进入倒计时；若尚未武装则自动武装。
     * 倒计时结束后自动开捕获；失败则回到预备并带错误。
     */
    fun startCountdown(scope: CoroutineScope) {
        val cur = _draft.value
        if (cur.phase != RecordPhase.Arm && cur.phase != RecordPhase.Countdown) return
        if (captureSession == null) {
            arm(cur.screenW, cur.screenH, cur.rotation)
        }
        countdownJob?.cancel()
        setPhase(
            _draft.value.copy(
                phase = RecordPhase.Countdown,
                countdownSec = countdownSeconds,
                error = null,
                steps = emptyList(),
                elapsedMs = 0L,
                paused = false,
            ),
        )
        countdownJob = scope.launch {
            for (left in countdownSeconds downTo 1) {
                _draft.value = _draft.value.copy(countdownSec = left)
                delay(1_000)
            }
            _draft.value = _draft.value.copy(countdownSec = 0)
            if (!beginCapture()) {
                // beginCapture 已写 error 并回 Arm
            }
        }
    }

    fun beginCapture(): Boolean {
        val session = captureSession ?: sessionFactory(captureListener).also { captureSession = it }
        val ok = session.start()
        if (!ok) {
            captureSession = null
            setPhase(
                RecordStudioDraft(
                    phase = RecordPhase.Arm,
                    error = "无法开始录制：请确认无障碍已开启且服务已连接",
                ),
            )
            return false
        }
        setPhase(
            _draft.value.copy(
                phase = RecordPhase.Capture,
                countdownSec = 0,
                error = null,
                steps = emptyList(),
                elapsedMs = 0L,
                paused = false,
            ),
        )
        return true
    }

    fun togglePause(): Boolean {
        if (_draft.value.phase != RecordPhase.Capture) return false
        val paused = captureSession?.pauseOrResume() ?: return false
        _draft.value = _draft.value.copy(paused = paused)
        return paused
    }

    fun stopCapture() {
        if (_draft.value.phase != RecordPhase.Capture &&
            _draft.value.phase != RecordPhase.Countdown
        ) {
            return
        }
        countdownJob?.cancel()
        val steps = captureSession?.stop().orEmpty().ifEmpty { _draft.value.steps }
        captureSession = null
        setPhase(
            _draft.value.copy(
                phase = RecordPhase.Review,
                steps = steps,
                countdownSec = 0,
                paused = false,
            ),
        )
    }

    fun updateReview(name: String, phrase: String) {
        _draft.value = _draft.value.copy(name = name, phrase = phrase)
    }

    fun discard() {
        countdownJob?.cancel()
        captureSession?.cancel()
        captureSession?.destroy()
        captureSession = null
        setPhase(RecordStudioDraft(phase = RecordPhase.Arm))
    }

    /** 提交为 ExecStep 列表；成功后回到预备。 */
    fun commit(name: String, phrase: String): List<ExecStep> {
        val snapshot = _draft.value.copy(name = name, phrase = phrase, phase = RecordPhase.Commit)
        _draft.value = snapshot
        _phase.value = RecordPhase.Commit
        val exec = MacroAdapter.toExecSteps(snapshot.steps)
        discard()
        return exec
    }

    private fun setPhase(draft: RecordStudioDraft) {
        _draft.value = draft
        _phase.value = draft.phase
    }
}
