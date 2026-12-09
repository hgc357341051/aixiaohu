package com.aixiaohuadb.recordstudio

enum class RecordPhase {
    Arm,
    Countdown,
    Capture,
    Review,
    Commit,
}

/** 录制步骤：坐标均为屏幕相对值 0..1。 */
sealed class NormalizedStep {
    data class Tap(val nx: Float, val ny: Float) : NormalizedStep()
    data class Swipe(
        val x1: Float,
        val y1: Float,
        val x2: Float,
        val y2: Float,
        val durationMs: Int,
    ) : NormalizedStep()

    data class Wait(val durationMs: Long) : NormalizedStep()
}

data class RecordDraft(
    val steps: List<NormalizedStep>,
    val name: String,
    val phrase: String,
    val screenW: Int,
    val screenH: Int,
    val rotation: Int,
)