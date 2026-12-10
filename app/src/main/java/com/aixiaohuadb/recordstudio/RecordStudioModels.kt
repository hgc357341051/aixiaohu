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
    /** 非致命提示（例如 ADB 采集降级）。 */
    val notice: String? = null,
    val screenW: Int = 0,
    val screenH: Int = 0,
    val rotation: Int = 0,
    /** 采集进入 Capture 后的实际方式；悬浮窗据此决定是否显示控制条。 */
    val captureKind: CaptureKind = CaptureKind.None,
)
