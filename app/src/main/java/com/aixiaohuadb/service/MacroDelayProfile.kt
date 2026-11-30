package com.aixiaohuadb.service

import com.aixiaohuadb.domain.macro.MacroStep
import com.aixiaohuadb.exec.ExecStep
import com.aixiaohuadb.exec.MAX_DELAY_MS
import kotlin.math.roundToLong

/**
 * 宏延迟策略。保留录制 / 统一秒数 / 快捷档位三种模式共用同一份持久化真源，
 * 宏编辑器与游戏内悬浮面板读写同一个 Store，避免两处设置互相覆盖。
 */
enum class MacroDelayMode { KEEP, UNIFIED, QUICK }

data class MacroDelayProfile(
    val mode: MacroDelayMode = MacroDelayMode.KEEP,
    val unifiedMs: Long = DEFAULT_UNIFIED_MS,
    val quickMs: Long = DEFAULT_QUICK_MS,
) {
    companion object {
        const val DEFAULT_UNIFIED_MS = 300L
        const val DEFAULT_QUICK_MS = 300L
    }

    /** 当前真正生效的步间延迟；KEEP 保留录制值，其余模式覆盖为同一步长。 */
    fun effectiveDelayMs(recordedMs: Long): Long = when (mode) {
        MacroDelayMode.KEEP -> recordedMs.coerceIn(0L, MAX_DELAY_MS)
        MacroDelayMode.UNIFIED -> unifiedMs.coerceIn(0L, MAX_DELAY_MS)
        MacroDelayMode.QUICK -> quickMs.coerceIn(0L, MAX_DELAY_MS)
    }
}

/** 快捷档位：0 / 0.1 / 0.3 / 0.5 / 1 秒，覆盖常见连招节奏。 */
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

/** 改写单步延迟，保留步骤 id 与坐标/时长，列表 key 与展开态不会丢。 */
fun MacroStep.withDelayMs(ms: Long): MacroStep {
    val safe = ms.coerceIn(0L, MAX_DELAY_MS)
    return when (this) {
        is MacroStep.Tap -> copy(delayBeforeMs = safe)
        is MacroStep.Swipe -> copy(delayBeforeMs = safe)
        is MacroStep.LongPress -> copy(delayBeforeMs = safe)
        is MacroStep.Wait -> copy(delayBeforeMs = safe)
    }
}

/**
 * 回放前应用延迟策略。MacroConfig.steps 是执行层的 List<ExecStep>，步间延迟在
 * delayAfterMs 上（Wait 用 ms 表示自身等待，不作为步间间隔）。统一/快捷模式把
 * 所有 Tap/Swipe/MultiGesture 的 delayAfterMs 覆写成同一值；KEEP 原样保留。
 * 首步的 delayAfterMs 在 MacroAdapter 里已由准备间隔归零，这里不再额外跳过。
 */
fun List<ExecStep>.withDelayProfile(profile: MacroDelayProfile): List<ExecStep> =
    if (profile.mode == MacroDelayMode.KEEP) {
        this
    } else {
        val target = profile.effectiveDelayMs(0L).coerceIn(0L, MAX_DELAY_MS)
        map { step ->
            when (step) {
                is ExecStep.Tap -> step.copy(delayAfterMs = target)
                is ExecStep.Swipe -> step.copy(delayAfterMs = target)
                is ExecStep.MultiGesture -> step.copy(delayAfterMs = target)
                is ExecStep.Wait, is ExecStep.Verify -> step
            }
        }
    }

/** DataStore 使用紧凑文本；坏数据回退默认策略，不让设置页崩溃。 */
object MacroDelayProfileCodec {
    fun encode(profile: MacroDelayProfile): String =
        listOf(profile.mode.name, profile.unifiedMs.toString(), profile.quickMs.toString())
            .joinToString("|")

    fun decode(raw: String?): MacroDelayProfile {
        if (raw.isNullOrBlank()) return MacroDelayProfile()
        return runCatching {
            val p = raw.split("|")
            if (p.size != 3) return MacroDelayProfile()
            MacroDelayProfile(
                mode = runCatching { MacroDelayMode.valueOf(p[0]) }.getOrDefault(MacroDelayMode.KEEP),
                unifiedMs = p[1].toLongOrNull()?.coerceIn(0L, MAX_DELAY_MS)
                    ?: MacroDelayProfile.DEFAULT_UNIFIED_MS,
                quickMs = p[2].toLongOrNull()?.coerceIn(0L, MAX_DELAY_MS)
                    ?: MacroDelayProfile.DEFAULT_QUICK_MS,
            )
        }.getOrDefault(MacroDelayProfile())
    }
}
