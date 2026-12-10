package com.aixiaohuadb.overlay

/** 悬浮按钮指向的目标：单个脚本，或脚本组合。 */
enum class PinTarget { Macro, Combo }

/** 悬浮按钮摆放方式：收在 Orb 展开的轨里，或脱离 Orb 独立成窗。 */
enum class PinPlacement { Rail, Standalone }

/** UI 上的三态：不显示 / 轨上 / 独立窗口。 */
enum class PinMode { None, Rail, Standalone }

/**
 * 一个悬浮按钮。每个按钮只对应一个目标，点击只跑它自己。
 * [fx]/[fy] 为独立窗口中心点占屏幕的比例，横竖屏切换后按比例还原。
 */
data class OverlayPin(
    val id: String,
    val target: PinTarget,
    val targetId: Long,
    val placement: PinPlacement = PinPlacement.Rail,
    val visible: Boolean = true,
    val fx: Float = 0.92f,
    val fy: Float = 0.40f,
    val sizeDp: Int = DEFAULT_SIZE_DP,
    val colorIdx: Int = 0,
    val label: String = "",
    val order: Int = 0,
) {
    companion object {
        const val MIN_SIZE_DP = 36
        const val MAX_SIZE_DP = 84
        const val DEFAULT_SIZE_DP = 52
        const val COLOR_COUNT = 6

        fun idFor(target: PinTarget, targetId: Long): String =
            "${if (target == PinTarget.Macro) "macro" else "combo"}:$targetId"
    }
}

/** 组合里的一项：跑哪个脚本，跑完后再等多久进入下一项。 */
data class ComboItem(val macroId: Long, val gapMs: Long = 300L)

/** 脚本组合：按顺序连续执行多个脚本（例如换装序列）。 */
data class MacroCombo(
    val id: Long,
    val name: String,
    val items: List<ComboItem>,
) {
    companion object {
        const val MAX_ITEMS = 20
        const val MAX_GAP_MS = 10_000L
    }
}

/** 内置悬浮窗开关；每个窗口都能单独控制显示。 */
data class OverlayPrefs(
    val masterEnabled: Boolean = true,
    val orbVisible: Boolean = true,
    val recordChipVisible: Boolean = true,
    val voiceChipVisible: Boolean = true,
    val orbFx: Float = 0.96f,
    val orbFy: Float = 0.55f,
    val migratedLegacy: Boolean = false,
)

/** 颜色盘：悬浮按钮底色，ARGB。 */
val PIN_COLORS: IntArray = intArrayOf(
    0xE60F766E.toInt(),
    0xE61D4ED8.toInt(),
    0xE67C3AED.toInt(),
    0xE6B45309.toInt(),
    0xE6BE123C.toInt(),
    0xE6334155.toInt(),
)
