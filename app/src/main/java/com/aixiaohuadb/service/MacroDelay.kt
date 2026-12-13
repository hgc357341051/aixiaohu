package com.aixiaohuadb.service

import com.aixiaohuadb.domain.macro.MacroStep
import com.aixiaohuadb.exec.MAX_DELAY_MS
import kotlin.math.roundToLong

/**
 * 步长延迟的共享纯函数。
 *
 * 延迟已经从"全局策略"下沉到每条脚本指令：MacroStep.delayBeforeMs（编辑器文案「步后间隔」）
 * 是唯一真源，编辑、保存、回放都直接读写它；回放映射为 ExecStep.delayAfterMs。
 * 编辑器里的"统一步后间隔"只是批量改写当前脚本步骤的快捷操作，不是运行时覆盖层，
 * 也不做跨宏静默覆盖。
 */

/** 快捷档位：0 / 0.1 / 0.3 / 0.5 / 1 秒，供脚本级批量与每步行快速套用。 */
val MACRO_QUICK_DELAYS_MS: List<Long> = listOf(0L, 100L, 300L, 500L, 1_000L)

/** 把秒数输入转换为毫秒；支持小数，非法值返回 null，越界夹到执行器统一上限。 */
fun parseDelaySeconds(text: String): Long? {
    val value = text.trim().toDoubleOrNull() ?: return null
    if (!value.isFinite() || value < 0.0) return null
    return (value * 1000.0).roundToLong().coerceIn(0L, MAX_DELAY_MS)
}

/** 毫秒转输入框文本，不带单位；整秒不带多余小数。 */
fun formatDelayInput(ms: Long): String {
    val safe = ms.coerceIn(0L, MAX_DELAY_MS)
    return if (safe % 1000L == 0L) (safe / 1000L).toString() else (safe / 1000.0).toString()
}

/** 毫秒转用户可读秒数；整秒不带多余小数。 */
fun formatDelayMs(ms: Long): String {
    val safe = ms.coerceIn(0L, MAX_DELAY_MS)
    return if (safe % 1000L == 0L) "${safe / 1000L} 秒" else "${safe / 1000.0} 秒"
}

/** 改写单步延迟，保留步骤 id、坐标、时长，列表 key 与展开态不会丢。 */
fun MacroStep.withDelayMs(ms: Long): MacroStep {
    val safe = ms.coerceIn(0L, MAX_DELAY_MS)
    return when (this) {
        is MacroStep.Tap -> copy(delayBeforeMs = safe)
        is MacroStep.Swipe -> copy(delayBeforeMs = safe)
        is MacroStep.LongPress -> copy(delayBeforeMs = safe)
        is MacroStep.Wait -> copy(delayBeforeMs = safe)
    }
}

/** 批量改写当前脚本全部步骤的步后间隔；不落盘，需编辑器保存。 */
fun List<MacroStep>.withDelayMsAll(ms: Long): List<MacroStep> = map { it.withDelayMs(ms) }
