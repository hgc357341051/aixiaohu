package com.aixiaohuadb.recordstudio

import com.aixiaohuadb.domain.macro.MacroAdapter
import com.aixiaohuadb.exec.ExecStep
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class RecordStudioDraft(
    val phase: RecordPhase = RecordPhase.Arm,
    val steps: List<NormalizedStep> = emptyList(),
    val name: String = "",
    val phrase: String = "",
    val screenW: Int = 0,
    val screenH: Int = 0,
    val rotation: Int = 0,
)

class RecordStudioController(
    private val sessionFactory: () -> StandardCaptureSession = { RecordingCaptureStub() },
) {
    private val _draft = MutableStateFlow(RecordStudioDraft())
    val draft: StateFlow<RecordStudioDraft> = _draft.asStateFlow()

    private val _phase = MutableStateFlow(RecordPhase.Arm)
    val phase: StateFlow<RecordPhase> = _phase.asStateFlow()

    private var captureSession: StandardCaptureSession? = null
    private var countdownJob: Job? = null

    fun arm(screenW: Int = 0, screenH: Int = 0, rotation: Int = 0) {
        countdownJob?.cancel()
        captureSession = sessionFactory()
        _draft.value = RecordStudioDraft(
            phase = RecordPhase.Arm,
            screenW = screenW,
            screenH = screenH,
            rotation = rotation,
        )
        _phase.value = RecordPhase.Arm
    }

    fun startCountdown(scope: CoroutineScope) {
        if (_draft.value.phase != RecordPhase.Arm) return
        countdownJob?.cancel()
        _draft.value = _draft.value.copy(phase = RecordPhase.Countdown)
        _phase.value = RecordPhase.Countdown
        countdownJob = scope.launch {
            repeat(3) {
                delay(1_000)
            }
            beginCapture()
        }
    }

    fun beginCapture() {
        val session = captureSession ?: return
        session.start { step ->
            _draft.value = _draft.value.copy(
                steps = _draft.value.steps + step,
            )
        }
        _draft.value = _draft.value.copy(phase = RecordPhase.Capture)
        _phase.value = RecordPhase.Capture
    }

    fun pauseCapture() {
        captureSession?.pause()
        _draft.value = _draft.value.copy(phase = RecordPhase.Arm)
        _phase.value = RecordPhase.Arm
    }

    fun resumeCapture() {
        captureSession?.resume()
        _draft.value = _draft.value.copy(phase = RecordPhase.Capture)
        _phase.value = RecordPhase.Capture
    }

    fun stopCapture() {
        captureSession?.stop()
        _draft.value = _draft.value.copy(phase = RecordPhase.Review)
        _phase.value = RecordPhase.Review
    }

    fun updateReview(name: String, phrase: String) {
        _draft.value = _draft.value.copy(name = name, phrase = phrase)
    }

    fun discard() {
        countdownJob?.cancel()
        captureSession = null
        _draft.value = RecordStudioDraft(phase = RecordPhase.Arm)
        _phase.value = RecordPhase.Arm
    }

    fun commit(name: String, phrase: String): List<ExecStep> {
        val snapshot = _draft.value.copy(
            name = name,
            phrase = phrase,
            phase = RecordPhase.Commit,
        )
        _draft.value = snapshot
        _phase.value = RecordPhase.Commit
        val steps = snapshot.steps.mapNotNull { it.toExecStep() }
        discard()
        return steps
    }

    private fun NormalizedStep.toExecStep(): ExecStep? = when (this) {
        is NormalizedStep.Tap -> ExecStep.Tap(
            x = (nx * MacroAdapter.BASE_WIDTH).toInt(),
            y = (ny * MacroAdapter.BASE_HEIGHT).toInt(),
        )
        is NormalizedStep.Swipe -> ExecStep.Swipe(
            fromX = (x1 * MacroAdapter.BASE_WIDTH).toInt(),
            fromY = (y1 * MacroAdapter.BASE_HEIGHT).toInt(),
            toX = (x2 * MacroAdapter.BASE_WIDTH).toInt(),
            toY = (y2 * MacroAdapter.BASE_HEIGHT).toInt(),
            durationMs = durationMs,
        )
        is NormalizedStep.Wait -> ExecStep.Wait(ms = durationMs)
    }
}