package com.aixiaohuadb.recognition

/**
 * 红脚本名称 → 语音指令词候选。
 *
 * 纯函数、无 Android 依赖，便于单测。只做确定性清洗：去扩展名、去时间戳/序号噪声、
 * 去标点空白；不引入拼音或语义猜测。返回 null 表示该名称不可作为候选。
 */
object AliasNameNormalizer {
    const val MIN_PHRASE_CHARS = 2
    const val MAX_PHRASE_CHARS = 12

    private val noisePatterns = listOf(
        Regex("^macro[-_ ]?", RegexOption.IGNORE_CASE),
        Regex("^脚本[-_ ]?"),
        Regex("^宏[-_ ]?"),
        Regex("\\d{6,}[-_]?\\d*"), // 时间戳 20260101-123456
        Regex("(^|[-_ ])[ivxld]\\d+([-_ ]|$)", RegexOption.IGNORE_CASE), // 版本 v2 / d3
        Regex("[-_ ]?\\(\\d+\\)$"), // 副本 (1)
        // 仅当数字前面有明确分隔符（空格/-/_）时才视为「副本序号」噪声删除。
        // 紧贴汉字的数字是名称内在编号（换名刀2 / 换复活甲1 / 装备1），
        // 用户用它区分同类脚本，必须保留，否则会与编号 1 的别名撞词被判冲突。
        Regex("[\\s_-]+\\d+$"),
    )

    /** 从一组来源名（文档名优先、文件名兜底）产出第一个合法候选。 */
    fun suggest(vararg names: String): String? = names
        .asSequence()
        .map(::normalize)
        .firstOrNull { it != null }

    fun normalize(raw: String): String? {
        var name = raw.trim()
        if (name.isBlank()) return null
        // 去常见扩展名
        name = name.replace(Regex("\\.(json|zip|txt|macro)$", RegexOption.IGNORE_CASE), "")
        noisePatterns.forEach { name = name.replace(it, " ") }
        // 归一化（小写、全角数字、去标点/空白）
        val cleaned = TextNormalizer.normalize(name)
        if (cleaned.length < MIN_PHRASE_CHARS || cleaned.length > MAX_PHRASE_CHARS) return null
        // 纯数字/纯单字母无辨识度，拒绝
        if (cleaned.all { it.isDigit() } || cleaned.all { it in 'a'..'z' }) return null
        return cleaned
    }
}
