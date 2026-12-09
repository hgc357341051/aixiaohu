package com.aixiaohuadb.asr

import com.aixiaohuadb.recognition.TextNormalizer

/**
 * 宏短语表 + 固定控制词；匹配前做与 ASR 相同的文本归一化。
 */
class IntentLexicon(
    phraseToMacroId: Map<String, Long> = emptyMap(),
) {
    @Volatile
    private var macroEntries: List<Pair<String, Long>> =
        phraseToMacroId.entries.map { TextNormalizer.normalize(it.key) to it.value }

    private val controlExact: Map<String, ResolveResult> = mapOf(
        TextNormalizer.normalize(CONTROL_EXIT) to ResolveResult.ControlExit,
        TextNormalizer.normalize(CONTROL_PAUSE) to ResolveResult.ControlPause,
        TextNormalizer.normalize(CONTROL_RESUME) to ResolveResult.ControlResume,
    )

    /** 全量替换宏短语表（控制词不变）。 */
    fun replacePhrases(phraseToMacroId: Map<String, Long>) {
        macroEntries = phraseToMacroId.entries.map { TextNormalizer.normalize(it.key) to it.value }
    }

    fun resolve(text: String): ResolveResult {
        val spoken = TextNormalizer.normalizeAsrOutput(text)
            .let(TextNormalizer::stripWakePrefix)
        if (spoken.isEmpty()) return ResolveResult.Unknown

        val macros = macroEntries
        controlExact[spoken]?.let { return it }
        macros.firstOrNull { it.first == spoken }?.let {
            return ResolveResult.Macro(it.second, it.first)
        }

        controlExact.keys.firstOrNull { levenshtein(spoken, it) == 1 }?.let {
            return controlExact.getValue(it)
        }
        macros.firstOrNull { levenshtein(spoken, it.first) == 1 }?.let {
            return ResolveResult.Macro(it.second, it.first)
        }

        return ResolveResult.Unknown
    }

    private fun levenshtein(a: String, b: String): Int {
        if (a == b) return 0
        if (a.isEmpty()) return b.length
        if (b.isEmpty()) return a.length

        var previous = IntArray(b.length + 1) { it }
        var current = IntArray(b.length + 1)
        for (i in 1..a.length) {
            current[0] = i
            for (j in 1..b.length) {
                val substitution = previous[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1
                current[j] = minOf(previous[j] + 1, current[j - 1] + 1, substitution)
            }
            val swap = previous
            previous = current
            current = swap
        }
        return previous[b.length]
    }

    sealed interface ResolveResult {
        data class Macro(val id: Long, val phrase: String) : ResolveResult
        data object ControlExit : ResolveResult
        data object ControlPause : ResolveResult
        data object ControlResume : ResolveResult
        data object Unknown : ResolveResult
    }

    companion object {
        const val CONTROL_EXIT = "退出"
        const val CONTROL_PAUSE = "暂停"
        const val CONTROL_RESUME = "继续"
    }
}
