package com.aixiaohuadb.recognition

import com.aixiaohuadb.macro.MacroBindingStore
import com.aixiaohuadb.service.MacroConfig
import com.aixiaohuadb.service.OverlayStore

/**
 * 别名预加载协调器：把纯规划结果落到别名存储与语音绑定表。
 *
 * 职责边界：只做「名称 → 别名 → 槽位绑定」的数据准备，绝不打开识别器或麦克风。
 * 实际 Grammar 重建由 RecognitionPipeline 在指令窗开始时按需读取 READY 别名完成。
 */
class AliasPreloader(
    private val aliasStore: ScriptAliasStore,
    private val bindingStore: MacroBindingStore,
    private val macrosProvider: () -> List<MacroConfig> = { OverlayStore.macros.value },
) {
    /** 对导入产出的候选执行预加载，返回最终别名状态。 */
    suspend fun preload(candidates: List<AliasCandidate>): List<ScriptAlias> {
        val previous = aliasStore.loadedAliases()
        val planned = planWithPrevious(candidates, previous)
        apply(planned, previous)
        return planned
    }

    /**
     * 新建/重命名宏后重载预热词：把已有别名全部保留，再追加新宏候选，做一次全量重规划。
     *
     * 关键：不能只传新宏一个候选——[apply] 会用 planned 整体 replaceAll，只传一个会丢掉其它别名；
     * 已有别名按原 phrase/origin 还原（USER 编辑过的指令词不会被脚本名覆盖）。
     * 关闭状态的脚本由规划器按 enabled 映射标记为 SKIPPED_DISABLED，不会进入 Grammar。
     *
     * @param macroId 新宏 id
     * @param name 新宏名称（红脚本名/用户命名）
     * 关闭状态的脚本由规划器按 macrosProvider 的 enabled 映射标记为 SKIPPED_DISABLED，
     * 不会进入 Grammar。
     */
    suspend fun preloadNewMacro(macroId: Long, name: String): List<ScriptAlias> {
        val previous = aliasStore.loadedAliases()
        // 已有别名原样保留（含用户编辑过的 phrase/origin），排除与新宏 id 相同的旧记录。
        val existing = previous
            .filterNot { it.macroId == macroId }
            .map { AliasCandidate(it.macroId, it.sourceName, it.phrase, it.origin) }
        val newCandidate = candidateFrom(macroId, name, null)
            ?: return previous // 名称无效：不改动任何既有别名
        val planned = planWithPrevious(existing + newCandidate, previous)
        apply(planned, previous)
        return planned
    }

    /**
     * 宏启用状态变化后重新校验：关闭的宏撤销绑定，重新启用的宏在槽位允许时恢复。
     *
     * 以 OverlayStore 当前宏状态为真源重建候选：
     * - GENERATED 别名从宏「当前名称」重新派生，避免旧的错误归一化词（如被删掉编号的
     *   「换名刀」）在开关切换后被继承；
     * - USER 别名保留用户编辑过的 phrase，不随改名覆盖；
     * - 关闭的宏仍保留别名记录（标 SKIPPED_DISABLED）以便恢复，但一定 unbind 槽位。
     *
     * 整体 replaceAll 保证每个宏只有一条别名，不重复、无残留绑定。
     */
    suspend fun revalidate(): List<ScriptAlias> {
        val previous = aliasStore.loadedAliases()
        if (previous.isEmpty()) return previous
        val candidates = revalidateCandidates(previous, macrosProvider())
        val planned = planWithPrevious(candidates, previous)
        apply(planned, previous)
        return planned
    }

    /**
     * 单个宏的开关切换：加入 / 移除对应预载词汇，状态即时同步。
     *
     * 与 [revalidate] 共用全量重规划，但入口语义更明确：
     * - 开启：从当前宏名派生候选（GENERATED）恢复 READY 并分配槽位；
     * - 关闭：规划器按 enabled=false 标记 SKIPPED_DISABLED，[apply] 会 unbind 槽位。
     *
     * 返回该宏最终的别名状态，供调用方埋点/提示。
     */
    suspend fun syncMacroEnabled(macroId: Long, enabled: Boolean): ScriptAlias? {
        val macro = macrosProvider().firstOrNull { it.macroId == macroId }
            ?: return null
        val previous = aliasStore.loadedAliases()
        val candidates = previous.map { alias ->
            when {
                alias.macroId == macroId && alias.origin == AliasOrigin.GENERATED ->
                    candidateFrom(macroId, macro.name, null)
                        ?: AliasCandidate(alias.macroId, alias.sourceName, alias.phrase, alias.origin)
                alias.macroId == macroId -> AliasCandidate(macroId, macro.name, alias.phrase, alias.origin)
                else -> AliasCandidate(alias.macroId, alias.sourceName, alias.phrase, alias.origin)
            }
        }.toMutableList()
        // 若该宏此前没有别名记录（例如关闭状态创建），开启时补一条候选，保证「加入预载词汇」。
        if (candidates.none { it.macroId == macroId }) {
            candidates += candidateFrom(macroId, macro.name, null)
                ?: AliasCandidate(macroId, macro.name, macro.name, AliasOrigin.GENERATED)
        }
        val planned = planWithPrevious(candidates, previous)
        apply(planned, previous)
        return planned.firstOrNull { it.macroId == macroId }
    }

    /** 用户取消某个别名：删除记录并释放槽位。 */
    suspend fun cancel(macroId: Long) {
        val previous = aliasStore.loadedAliases()
        previous.firstOrNull { it.macroId == macroId }?.let { old ->
            if (old.slot >= 0) bindingStore.unbind(old.slot)
        }
        aliasStore.remove(macroId)
    }

    /** 用户编辑指令词后重新预加载；编辑过的别名标记为 USER 来源。 */
    suspend fun confirm(macroId: Long, editedPhrase: String): ScriptAlias? {
        val previous = aliasStore.loadedAliases()
        val target = previous.firstOrNull { it.macroId == macroId } ?: return null
        val candidate = AliasCandidate(
            macroId = macroId,
            sourceName = target.sourceName,
            phrase = editedPhrase,
            origin = if (editedPhrase != target.phrase) AliasOrigin.USER else target.origin,
        )
        // 排除自身对短语/槽位的占用，让编辑后的别名重新参与冲突与槽位分配。
        val others = previous.filterNot { it.macroId == macroId }
        val planned = planWithPrevious(listOf(candidate), others).firstOrNull() ?: return null
        applyToAlias(planned, previous)
        return planned
    }

    /**
     * 宏库「语音说法」入口：无别名则先建一条，再写成 USER 短语。
     * 对外只暴露 phrase → macroId，不再让用户碰槽位概念。
     */
    suspend fun setVoicePhrase(macroId: Long, phrase: String): ScriptAlias? {
        val trimmed = phrase.trim()
        if (trimmed.isEmpty()) return null
        val macros = macrosProvider()
        val macro = macros.firstOrNull { it.macroId == macroId } ?: return null
        val previous = aliasStore.loadedAliases()
        if (previous.none { it.macroId == macroId }) {
            preloadNewMacro(macroId, macro.name)
        }
        return confirm(macroId, trimmed)
    }

    private suspend fun planWithPrevious(
        candidates: List<AliasCandidate>,
        previous: List<ScriptAlias>,
    ): List<ScriptAlias> {
        val enabled = macrosProvider().associate { it.macroId to it.enabled }
        // 旧别名占用的槽位由 previous 逻辑重新申领，避免被算作「用户手动占用」。
        val aliasSlots = previous.filter { it.slot >= 0 }.map { it.slot }.toSet()
        val occupied = bindingStore.loadedBindings()
            .map { it.slot }
            .filterNot { it in aliasSlots }
            .toSet()
        return AliasPreloadPlanner.plan(
            PreloadInput(
                candidates = candidates,
                enabled = enabled,
                occupiedSlots = occupied,
                previous = previous,
            ),
        )
    }

    private suspend fun apply(planned: List<ScriptAlias>, previous: List<ScriptAlias>) {
        aliasStore.replaceAll(planned)
        // 撤销本次不再 READY 的旧别名绑定，防止停用/冲突别名仍留在 Grammar。
        val readyIds = planned.filter { it.isReady }.map { it.macroId to it.slot }.toSet()
        previous.filter { it.isReady && (it.macroId to it.slot) !in readyIds }
            .forEach { bindingStore.unbind(it.slot) }
        planned.filter { it.isReady }.forEach { alias ->
            bindingStore.bind(alias.slot, alias.macroId, alias.phrase)
        }
    }

    /** 只改别名记录、不动其它别名绑定（用于单条确认）。 */
    private suspend fun applyToAlias(alias: ScriptAlias, previous: List<ScriptAlias>) {
        val updated = previous.filterNot { it.macroId == alias.macroId } + alias
        aliasStore.replaceAll(updated)
        previous.firstOrNull { it.macroId == alias.macroId }?.let { old ->
            if (old.slot >= 0 && old.slot != alias.slot) bindingStore.unbind(old.slot)
        }
        if (alias.isReady) bindingStore.bind(alias.slot, alias.macroId, alias.phrase)
    }

    companion object {
        /**
         * 从当前宏名重算 revalidate 候选（纯函数）：
         * GENERATED 走统一 normalizer，USER 保留原 sourceName/phrase。
         */
        internal fun revalidateCandidates(
            previous: List<ScriptAlias>,
            macros: List<MacroConfig>,
        ): List<AliasCandidate> {
            val byId = macros.associateBy { it.macroId }
            return previous.map { alias ->
                val macro = byId[alias.macroId]
                when {
                    alias.origin == AliasOrigin.GENERATED && macro != null ->
                        candidateFrom(alias.macroId, macro.name, null)
                            ?: AliasCandidate(alias.macroId, alias.sourceName, alias.phrase, alias.origin)
                    else -> AliasCandidate(alias.macroId, alias.sourceName, alias.phrase, alias.origin)
                }
            }
        }

        /** 从红脚本文档名/文件名构造候选；文档名优先。 */
        fun candidateFrom(macroId: Long, docName: String, fileName: String?): AliasCandidate? {
            val phrase = AliasNameNormalizer.suggest(docName, fileName ?: "")
                ?: return null
            return AliasCandidate(
                macroId = macroId,
                sourceName = docName.ifBlank { fileName.orEmpty() },
                phrase = phrase,
                origin = AliasOrigin.GENERATED,
            )
        }
    }
}
