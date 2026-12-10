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
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 唯一录制会话（App「录制」与悬浮窗「录」共用）。
 * Idle → Arming → Countdown → Capturing ⇄ Paused → Review → Idle
 */
class RecordSession(
    private val sessionFactory: (CaptureListener) -> StandardCaptureSession,
    private val countdownSeconds: Int = 3,
) {
    private val _draft = MutableStateFlow(RecordStudioDraft())
    val draft: StateFlow<RecordStudioDraft> = _draft.asStateFlow()

    private val _phase = MutableStateFlow(RecordPhase.Arm)
    val phase: StateFlow<RecordPhase> = _phase

    /** 兼容旧名：Controller 已并入本类。 */
    val recordStudioPhase: StateFlow<RecordPhase> get() = phase

    private var captureSession: StandardCaptureSession? = null
    private var countdownJob: Job? = null
    private val starting = AtomicBoolean(false)

    var bringToFrontHandler: (() -> Unit)? = null
    var onEnteredCapture: (() -> Unit)? = null

    private val captureListener = object : CaptureListener {
        override fun onStep(step: MacroStep) {
            _draft.update { cur ->
                if (cur.phase != RecordPhase.Capture || cur.paused) cur
                else cur.copy(steps = cur.steps + step)
            }
        }

        override fun onTick(elapsedMs: Long, stepCount: Int) {
            _draft.update { cur ->
                if (cur.phase != RecordPhase.Capture) cur else cur.copy(elapsedMs = elapsedMs)
            }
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
            starting.set(false)
            captureSession?.destroy()
            captureSession = null
            setPhase(RecordStudioDraft(phase = RecordPhase.Arm, error = message))
            bringToFrontHandler?.invoke()
        }

        override fun onNotice(message: String) {
            _draft.update { it.copy(notice = message) }
        }
    }

    fun isBusy(): Boolean {
        val p = _phase.value
        return p == RecordPhase.Countdown || p == RecordPhase.Capture || starting.get()
    }

    fun arm(screenW: Int = 0, screenH: Int = 0, rotation: Int = 0) {
        countdownJob?.cancel()
        captureSession?.destroy()
        captureSession = sessionFactory(captureListener)
        starting.set(false)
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
     * 唯一开录入口。若尚未武装则自动武装。
     * @return false 表示已在录制或无法启动倒计时
     */
    fun start(scope: CoroutineScope, screenW: Int = 0, screenH: Int = 0): Boolean {
        if (isBusy()) return false
        if (_draft.value.phase != RecordPhase.Arm) return false
        arm(screenW, screenH)
        return startCountdown(scope)
    }

    fun startCountdown(scope: CoroutineScope): Boolean {
        val cur = _draft.value
        if (cur.phase != RecordPhase.Arm && cur.phase != RecordPhase.Countdown) return false
        if (!starting.compareAndSet(false, true)) return false
        if (captureSession == null) {
            arm(cur.screenW, cur.screenH, cur.rotation)
        }
        countdownJob?.cancel()
        setPhase(
            _draft.value.copy(
                phase = RecordPhase.Countdown,
                countdownSec = countdownSeconds,
                error = null,
                notice = null,
                steps = emptyList(),
                elapsedMs = 0L,
                paused = false,
            ),
        )
        countdownJob = scope.launch {
            try {
                for (left in countdownSeconds downTo 1) {
                    _draft.update { it.copy(countdownSec = left) }
                    delay(1_000)
                }
                _draft.update { it.copy(countdownSec = 0) }
                beginCapture()
            } finally {
                starting.set(false)
            }
        }
        return true
    }

    suspend fun beginCapture(): Boolean {
        val session = captureSession ?: sessionFactory(captureListener).also { captureSession = it }
        val ok = session.start()
        if (!ok) {
            captureSession = null
            val previousError = _draft.value.error
            setPhase(
                RecordStudioDraft(
                    phase = RecordPhase.Arm,
                    error = previousError ?: "无法开始录制：请连接 ADB，或开启无障碍并确认服务已连接",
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
                captureKind = session.kind,
            ),
        )
        onEnteredCapture?.invoke()
        return true
    }

    fun togglePause(): Boolean {
        if (_draft.value.phase != RecordPhase.Capture) return false
        val paused = captureSession?.pauseOrResume() ?: return false
        _draft.update { it.copy(paused = paused) }
        return paused
    }

    fun stopCapture() {
        if (_draft.value.phase != RecordPhase.Capture &&
            _draft.value.phase != RecordPhase.Countdown
        ) {
            return
        }
        countdownJob?.cancel()
        starting.set(false)
        val steps = captureSession?.stop().orEmpty().ifEmpty { _draft.value.steps }
        captureSession = null
        setPhase(
            _draft.value.copy(
                phase = RecordPhase.Review,
                steps = steps,
                countdownSec = 0,
                paused = false,
                captureKind = CaptureKind.None,
            ),
        )
    }

    fun updateReview(name: String, phrase: String) {
        _draft.update { it.copy(name = name, phrase = phrase) }
    }

    fun discard() {
        countdownJob?.cancel()
        starting.set(false)
        captureSession?.cancel()
        captureSession?.destroy()
        captureSession = null
        setPhase(RecordStudioDraft(phase = RecordPhase.Arm))
    }

    fun commit(name: String, phrase: String): List<ExecStep> {
        val snapshot = _draft.value.copy(name = name, phrase = phrase, phase = RecordPhase.Commit)
        _draft.value = snapshot
        _phase.value = RecordPhase.Commit
        val exec = MacroAdapter.toExecSteps(snapshot.steps)
        val steps = snapshot.steps
        discard()
        lastCommittedSteps = steps
        return exec
    }

    /** 最近一次提交的 MacroStep，供 MacroRepository 落盘真源。 */
    var lastCommittedSteps: List<MacroStep> = emptyList()
        private set

    private fun setPhase(draft: RecordStudioDraft) {
        _draft.value = draft
        _phase.value = draft.phase
    }
}

/** @deprecated 使用 [RecordSession]；保留类型别名减少迁移摩擦。 */
typealias RecordStudioController = RecordSession
