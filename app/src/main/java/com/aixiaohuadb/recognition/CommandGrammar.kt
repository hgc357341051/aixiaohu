package com.aixiaohuadb.recognition

import com.aixiaohuadb.config.LabelBook

/** 一个可被 ASR 识别并映射回执行槽位的短语。
 * [origin] 决定同分时的优先级：用户输入别名优先于脚本名派生别名。
 */
data class RecognitionPhrase(
    val slot: Int,
    val phrase: String,
    val origin: AliasOrigin = AliasOrigin.USER,
)

/** ASR 会话上下文：语法串与匹配表必须来自同一份数据。 */
data class RecognitionContext(
    val grammar: String,
    val phrases: List<RecognitionPhrase>,
)

/**
 * Vosk Grammar 构造器。
 *
 * grammar 是 JSON 字符串数组；[unk] 必须保留，否则语法外语音会被强行压成某个宏。
 *
 * Vosk 小中文模型的词表按单字/短词切分，不认识“换名刀”这种整段中文字串：
 * 直接写入会触发 `Ignoring word missing in vocabulary`。这里只把 grammar 条目
 * 转成空格分词的 ASR 词序列；`RecognitionContext.phrases` 仍保存原始短语，
 * 由 IntentResolver 对去掉空格后的转写做槽位映射。
 */
object CommandGrammar {
    fun build(macroPhrases: List<RecognitionPhrase>): String {
        val entries = LinkedHashSet<String>()

        fun addPhrase(raw: String) {
            val tokenized = tokenize(raw)
            if (tokenized.isNotEmpty()) entries.add(tokenized)
        }

        LabelBook.wakeVariants.values.flatten().forEach(::addPhrase)
        LabelBook.controlPhrases.values.flatten().forEach(::addPhrase)
        macroPhrases.forEach { addPhrase(it.phrase) }
        entries.add("[unk]")
        return entries.joinToString(prefix = "[", postfix = "]") { quote(it) }
    }

    /** "换名刀" -> "换 名 刀"；"Open1" -> "open 1"。标点与空白不进入 ASR 词表。 */
    private fun tokenize(raw: String): String {
        val normalized = TextNormalizer.normalize(raw)
        val tokens = mutableListOf<String>()
        val latinOrDigit = StringBuilder()

        fun flushLatinOrDigit() {
            if (latinOrDigit.isNotEmpty()) {
                tokens += latinOrDigit.toString()
                latinOrDigit.clear()
            }
        }

        normalized.forEach { c ->
            when {
                isCjkIdeograph(c) -> {
                    flushLatinOrDigit()
                    tokens += c.toString()
                }
                c.isLetterOrDigit() -> latinOrDigit.append(c)
                else -> flushLatinOrDigit()
            }
        }
        flushLatinOrDigit()
        return tokens.joinToString(" ")
    }

    private fun isCjkIdeograph(c: Char): Boolean = c.code in 0x3400..0x4DBF ||
        c.code in 0x4E00..0x9FFF ||
        c.code in 0xF900..0xFAFF

    private fun quote(value: String): String = buildString(value.length + 2) {
        append('"')
        value.forEach { c ->
            when (c) {
                '"' -> append("\\\"")
                '\\' -> append("\\\\")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> append(c)
            }
        }
        append('"')
    }
}
