package com.aixiaohuadb.macro

import com.aixiaohuadb.domain.macro.MacroAdapter
import com.aixiaohuadb.domain.macro.MacroDocument
import com.aixiaohuadb.domain.macro.MacroStep
import com.aixiaohuadb.domain.macro.ScreenSpec
import com.aixiaohuadb.service.MacroConfig
import com.aixiaohuadb.service.OverlayStore
import kotlinx.coroutines.flow.StateFlow

/**
 * 宏真源门面：编辑侧认 [MacroStep]；落盘仍经 OverlayStore（ExecStep）以兼容执行链。
 * 产品层不再暴露 14 槽；说法走 phrase→macroId。
 */
class MacroRepository(
    private val favorites: MacroFavoritesStore,
) {
    val macros: StateFlow<List<MacroConfig>> = OverlayStore.macros
    val favoriteIds: StateFlow<List<Long>> = favorites.ids

    fun listDocuments(): List<MacroDocument> = OverlayStore.macros.value.map { cfg ->
        MacroDocument(
            id = cfg.macroId.toString(),
            name = cfg.name,
            createdAt = 0L,
            updatedAt = 0L,
            enabled = cfg.enabled,
            screen = ScreenSpec(MacroAdapter.BASE_WIDTH, MacroAdapter.BASE_HEIGHT, 0),
            steps = MacroAdapter.fromExecSteps(cfg.steps),
        )
    }

    fun stepsOf(macroId: Long): List<MacroStep> {
        val cfg = OverlayStore.macros.value.firstOrNull { it.macroId == macroId } ?: return emptyList()
        return MacroAdapter.fromExecSteps(cfg.steps)
    }

    fun saveNew(name: String, steps: List<MacroStep>, enabled: Boolean = true): Long {
        val exec = MacroAdapter.toExecSteps(steps.take(MAX_STEPS))
        return OverlayStore.saveMacro(name = name, steps = exec, enabled = enabled)
    }

    fun updateSteps(macroId: Long, name: String, steps: List<MacroStep>) {
        val exec = MacroAdapter.toExecSteps(steps.take(MAX_STEPS))
        OverlayStore.updateMacro(macroId, name, exec)
    }

    fun delete(macroId: Long) {
        OverlayStore.removeMacro(macroId)
        favorites.remove(macroId)
    }

    fun setEnabled(macroId: Long, enabled: Boolean) {
        OverlayStore.setMacroEnabled(macroId, enabled)
    }

    fun toggleFavorite(macroId: Long) = favorites.toggle(macroId)

    companion object {
        const val SOFT_STEP_WARN = 40
        const val MAX_STEPS = 200
    }
}
