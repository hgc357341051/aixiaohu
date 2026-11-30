package com.aixiaohuadb.recognition

import com.aixiaohuadb.config.AsrConfig
import com.aixiaohuadb.config.LabelBook
import com.aixiaohuadb.inference.api.ControlWord

/** ASR 转写后的纯语义结果，不携带音频、声纹或用户标识。 */
sealed interface RecognitionIntent {
    data class Control(
        val word: ControlWord,
        val score: Float,
        val matchedPhrase: String,
        val fuzzy: Boolean,
    ) : RecognitionIntent

    data class Macro(
        val slot: Int,
        val score: Float,
        val matchedPhrase: String,
        val fuzzy: Boolean,
        val origin: AliasOrigin = AliasOrigin.USER,
    ) : RecognitionIntent

    data object Unknown : RecognitionIntent
}

/**
 * Grammar 输出 → 控制词 / 宏槽位。
 *
 * 精确匹配优先；模糊匹配只纠正 1 个字且必须超过 minScore，避免短短语串槽。
 */
class IntentResolver(
    private val configProvider: () -> AsrConfig,
) {
    fun resolve(transcript: String, phrases: List<RecognitionPhrase>): RecognitionIntent {
        val spoken = TextNormalizer.normalizeAsrOutput(transcript)
            .let(TextNormalizer::stripWakePrefix)
        if (spoken.isEmpty()) return RecognitionIntent.Unknown

        val config = configProvider()
        var best: RecognitionIntent = RecognitionIntent.Unknown
        var bestScore = Float.NEGATIVE_INFINITY

        fun consider(candidate: RecognitionIntent, score: Float) {
            if (score > bestScore || (score == bestScore && priority(candidate) > priority(best))) {
                best = candidate
                bestScore = score
            }
        }

        LabelBook.controlPhrases.forEach { (word, aliases) ->
            aliases.forEach { alias ->
                match(spoken, TextNormalizer.normalize(alias), config)?.let { (score, fuzzy) ->
                    consider(
                        RecognitionIntent.Control(word, score, alias, fuzzy),
                        score,
                    )
                }
            }
        }

        phrases.forEach { phrase ->
            match(spoken, TextNormalizer.normalize(phrase.phrase), config)?.let { (score, fuzzy) ->
                consider(
                    RecognitionIntent.Macro(phrase.slot, score, phrase.phrase, fuzzy, phrase.origin),
                    score,
                )
            }
        }

        return if (bestScore >= config.minScore) best else RecognitionIntent.Unknown
    }

    private fun match(
        spoken: String,
        alias: String,
        config: AsrConfig,
    ): Pair<Float, Boolean>? {
        if (alias.isEmpty()) return null
        if (spoken == alias) return 1f to false
        if (!config.fuzzyEnabled || config.maxEditDistance <= 0) return null
        if (spoken.length < 2 || alias.length < 2) return null

        val distance = levenshtein(spoken, alias)
        if (distance > config.maxEditDistance || distance >= maxOf(spoken.length, alias.length)) return null
        val score = 1f - distance.toFloat() / maxOf(spoken.length, alias.length).toFloat()
        if (score < config.minScore) return null
        return score to true
    }

    /**
     * 同分优先级：控制词 > 用户输入别名 > 脚本名派生别名。
     * 精确/模糊已由 score 区分（精确恒为 1f），这里只处理完全同分的情况。
     */
    private fun priority(intent: RecognitionIntent): Int = when (intent) {
        is RecognitionIntent.Control -> 3
        is RecognitionIntent.Macro -> if (intent.origin == AliasOrigin.USER) 2 else 1
        RecognitionIntent.Unknown -> 0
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
}
