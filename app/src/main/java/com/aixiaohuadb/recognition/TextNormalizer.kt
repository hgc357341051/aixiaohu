package com.aixiaohuadb.recognition

import com.aixiaohuadb.config.LabelBook
import java.util.Locale

/**
 * Vosk 输出与用户绑定短语的统一归一化。
 *
 * 目标：只做无损、可解释的清洗；不引入拼音、同音词表等会放大误触发的语义猜测。
 */
object TextNormalizer {
    /** 常见识别混淆仅在唤醒/名字这类固定词上做白名单修正，不作用于用户宏短语。 */
    private val asrConfusions = listOf(
        "李好" to "你好",
        "小湖" to "小胡",
        "小壶" to "小胡",
    )

    fun normalize(raw: String): String {
        val normalized = buildString(raw.length) {
            raw.trim().lowercase(Locale.ROOT).forEach { c ->
                append(when (c) {
                    in '\uFF10'..'\uFF19' -> ('0'.code + (c.code - '\uFF10'.code)).toChar()
                    else -> c
                })
            }
        }
        return normalized.filterNot(::isIgnorable)
    }

    /** 指令窗首帧可能残留唤醒词，去掉已知唤醒前缀后再做意图匹配。 */
    fun stripWakePrefix(raw: String): String {
        val normalized = normalize(raw)
        val prefixes = LabelBook.wakeVariants.values
            .flatten()
            .map(::normalize)
            .filter { it.isNotEmpty() }
            .distinct()
            .sortedByDescending { it.length }
        return prefixes.firstOrNull { normalized.startsWith(it) }
            ?.let { normalized.removePrefix(it) }
            ?: normalized
    }

    /** 只对 ASR 转写做固定词修正，避免改变用户自己配置的短语。 */
    fun normalizeAsrOutput(raw: String): String {
        var value = normalize(raw)
        asrConfusions.forEach { (from, to) -> value = value.replace(from, to) }
        return value
    }

    private fun isIgnorable(c: Char): Boolean {
        if (c.isWhitespace() || c.isISOControl()) return true
        return when (Character.getType(c)) {
            Character.CONNECTOR_PUNCTUATION.toInt(),
            Character.DASH_PUNCTUATION.toInt(),
            Character.START_PUNCTUATION.toInt(),
            Character.END_PUNCTUATION.toInt(),
            Character.INITIAL_QUOTE_PUNCTUATION.toInt(),
            Character.FINAL_QUOTE_PUNCTUATION.toInt(),
            Character.OTHER_PUNCTUATION.toInt(),
            Character.MATH_SYMBOL.toInt(),
            Character.CURRENCY_SYMBOL.toInt(),
            -> true

            else -> false
        }
    }
}
