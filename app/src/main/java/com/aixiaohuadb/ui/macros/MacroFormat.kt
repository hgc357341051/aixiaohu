package com.aixiaohuadb.ui.macros

import com.aixiaohuadb.domain.macro.MacroStep
import kotlin.math.roundToInt

internal fun macroStepDurationMs(step: MacroStep): Long = step.delayBeforeMs + when (step) {
    is MacroStep.Tap -> step.durationMs.toLong()
    is MacroStep.Swipe -> step.durationMs.toLong()
    is MacroStep.LongPress -> step.durationMs.toLong()
    is MacroStep.Wait -> step.waitMs
}

/** 时长文案：毫秒 / 秒两档，避免列表里出现 5 位数字 */
internal fun formatMacroDuration(ms: Long): String = when {
    ms <= 0L -> "0 秒"
    ms < 1000L -> "$ms 毫秒"
    ms % 1000L == 0L -> "${ms / 1000L} 秒"
    ms < 10_000L -> "${ms / 1000L}.${(ms % 1000L) / 100L} 秒"
    else -> "${(ms / 1000.0).roundToInt()} 秒"
}
