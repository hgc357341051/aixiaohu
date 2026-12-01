package com.aixiaohuadb.recognition

import com.aixiaohuadb.macro.VoiceMacroBinding

/** 单个待预加载候选：通常由红脚本名称派生，用户可覆盖 phrase/origin。 */
data class AliasCandidate(
    val macroId: Long,
    val sourceName: String,
    val phrase: String,
    val origin: AliasOrigin,
)

/** 规划输入中已占用的槽位来源：既有语音绑定。 */
data class PreloadInput(
    val candidates: List<AliasCandidate>,
    /** macroId -> 是否启用；关闭的宏跳过预加载。 */
    val enabled: Map<Long, Boolean>,
    /** 已被用户手动绑定占用的槽位，不得分配给别名。 */
    val occupiedSlots: Set<Int>,
    /** 上一次的别名，用于保留已分配槽位、避免每次导入重新洗牌。 */
    val previous: List<ScriptAlias> = emptyList(),
)

/**
 * 预加载规划器（纯 Kotlin，可单测）。
 *
 * 输出每个候选的最终状态；READY 别名带唯一槽位。规则：
 * 1. 关闭的宏 → SKIPPED_DISABLED；
 * 2. 与保留词/已用短语冲突 → SKIPPED_CONFLICT；
 * 3. 非法名称 → SKIPPED_INVALID；
 * 4. 通过校验但无空闲槽位 → FAILED；
 * 5. 通过校验且有槽位 → READY。
 */
object AliasPreloadPlanner {
    fun plan(input: PreloadInput): List<ScriptAlias> {
        val reserved = AliasValidator.reservedPhrases()
        val previousSlot = input.previous.associateBy({ it.macroId }, { it.slot })
        val usedSlots = input.occupiedSlots.toMutableSet()
        val usedPhrases = mutableSetOf<String>()
        val results = mutableListOf<ScriptAlias>()

        val candidateIds = input.candidates.map { it.macroId }.toSet()
        // 只把「本次未重新规划的旧别名」视为既定占用；本次候选自身的旧短语/槽位
        // 必须留空，否则会被自己的旧短语判为冲突、自己的旧槽位判为占用。
        input.previous.filter { it.isReady && it.macroId !in candidateIds }.forEach { old ->
            usedSlots += old.slot
            usedPhrases += TextNormalizer.normalize(old.phrase)
        }

        input.candidates.distinctBy { it.macroId }.forEach { candidate ->
            val phrase = when (candidate.origin) {
                AliasOrigin.GENERATED ->
                    AliasNameNormalizer.normalize(candidate.sourceName).orEmpty().ifBlank { candidate.phrase }
                AliasOrigin.USER -> candidate.phrase
            }
            val alias = ScriptAlias(
                macroId = candidate.macroId,
                sourceName = candidate.sourceName,
                phrase = phrase,
                origin = candidate.origin,
                state = AliasState.QUEUED,
            )
            val validation = AliasValidator.validate(
                candidate = alias,
                macroEnabled = input.enabled[candidate.macroId] ?: false,
                reserved = reserved,
                usedPhrases = usedPhrases,
            )
            if (!validation.accepted) {
                results += alias.copy(state = validation.state, reason = validation.reason, slot = -1)
                return@forEach
            }
            val normalized = TextNormalizer.normalize(phrase)
            val slot = allocateSlot(
                preferred = previousSlot[candidate.macroId] ?: -1,
                usedSlots = usedSlots,
            )
            if (slot == null) {
                results += alias.copy(
                    state = AliasState.FAILED,
                    reason = "语音槽位已满（0..13）",
                    slot = -1,
                )
                return@forEach
            }
            usedSlots += slot
            usedPhrases += normalized
            results += alias.copy(state = AliasState.READY, slot = slot)
        }
        return results
    }

    private fun allocateSlot(preferred: Int, usedSlots: Set<Int>): Int? {
        if (VoiceMacroBinding.isBindable(preferred) && preferred !in usedSlots) return preferred
        return (VoiceMacroBinding.MIN_SLOT..VoiceMacroBinding.MAX_SLOT).firstOrNull {
            VoiceMacroBinding.isBindable(it) && it !in usedSlots
        }
    }
}
