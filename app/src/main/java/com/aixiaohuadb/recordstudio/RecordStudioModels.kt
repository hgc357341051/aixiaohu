package com.aixiaohuadb.recordstudio

import com.aixiaohuadb.domain.macro.MacroStep

enum class RecordPhase {
    Arm,
    Countdown,
    Capture,
    Review,
    Commit,
}

data class RecordStudioDraft(
    val phase: RecordPhase = RecordPhase.Arm,
    val steps: List<MacroStep> = emptyList(),
    val name: String = "",
    val phrase: String = "",
    /** 倒计时剩余秒；仅 Countdown 阶段有意义。 */
    val countdownSec: Int = 0,
    val elapsedMs: Long = 0L,
    val paused: Boolean = false,
    val error: String? = null,
    val screenW: Int = 0,
    val screenH: Int = 0,
    val rotation: Int = 0,
)
