package com.aixiaohuadb.recognition

import com.aixiaohuadb.config.LabelBook

data class AliasValidation(
    val state: AliasState,
    val reason: String = "",
) {
    val accepted: Boolean get() = state == AliasState.READY
}

/**
 * 别名预加载校验（纯 Kotlin）。
 *
 * 三道闸门：停用脚本跳过、非法/空短语跳过、与保留词或已占用短语冲突跳过。
 * 校验输入全部是归一化后的集合，调用方负责从 LabelBook / 绑定表 / 已有别名构造。
 */
object AliasValidator {
    /** 系统保留说法：唤醒词与全部控制词，任何别名都不得占用。 */
    fun reservedPhrases(): Set<String> = buildSet {
        LabelBook.wakeVariants.values.flatten().forEach { add(TextNormalizer.normalize(it)) }
        LabelBook.controlPhrases.values.flatten().forEach { add(TextNormalizer.normalize(it)) }
        remove("")
    }

    fun validate(
        candidate: ScriptAlias,
        macroEnabled: Boolean,
        reserved: Set<String> = reservedPhrases(),
        usedPhrases: Set<String> = emptySet(),
    ): AliasValidation {
        if (!macroEnabled) {
            return AliasValidation(AliasState.SKIPPED_DISABLED, "宏已停用，跳过预加载")
        }
        val phrase = TextNormalizer.normalize(candidate.phrase)
        if (phrase.isEmpty() ||
            phrase.length < AliasNameNormalizer.MIN_PHRASE_CHARS ||
            phrase.length > AliasNameNormalizer.MAX_PHRASE_CHARS ||
            phrase.all { it.isDigit() }
        ) {
            return AliasValidation(AliasState.SKIPPED_INVALID, "指令词为空或长度不合法")
        }
        if (phrase in reserved) {
            return AliasValidation(AliasState.SKIPPED_CONFLICT, "与唤醒词/控制词冲突")
        }
        if (phrase in usedPhrases) {
            return AliasValidation(AliasState.SKIPPED_CONFLICT, "指令词与已有别名重复")
        }
        return AliasValidation(AliasState.READY)
    }
}
