package com.aixiaohuadb.ui.macros

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aixiaohuadb.di.AppContainer
import com.aixiaohuadb.overlay.ComboItem
import com.aixiaohuadb.overlay.OverlayPinStore
import com.aixiaohuadb.overlay.PinMode
import com.aixiaohuadb.overlay.PinTarget
import com.aixiaohuadb.service.MacroTransferManager
import com.aixiaohuadb.service.OverlayStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class MacroLibraryUiState(
    val busy: Boolean = false,
    val ok: Boolean? = null,
    val message: String = "",
    val query: String = "",
    /** 导入后待确认的说法（macroId → 建议短语）。 */
    val pendingPhraseConfirm: Pair<Long, String>? = null,
)

/**
 * 宏库 VM：列表过滤、启停、导入导出、说法。
 * 不再混装按键映射 / 收藏 Peek / WebDAV 备份（备份回设置）。
 */
class MacroLibraryViewModel(
    context: Context,
    private val container: AppContainer,
) : ViewModel() {
    private val appContext = context.applicationContext
    private val _ui = MutableStateFlow(MacroLibraryUiState())
    val ui: StateFlow<MacroLibraryUiState> = _ui.asStateFlow()

    val macros = OverlayStore.macros
    val pins = OverlayPinStore.pins
    val combos = OverlayPinStore.combos
    val aliases = container.scriptAliasStore.aliases

    fun setQuery(q: String) = _ui.update { it.copy(query = q) }

    fun clearMessage() = _ui.update { it.copy(ok = null, message = "", pendingPhraseConfirm = null) }

    fun setEnabled(macroId: Long, enabled: Boolean) {
        container.setMacroEnabled(macroId, enabled)
        _ui.update {
            it.copy(ok = true, message = if (enabled) "已启用" else "已停用")
        }
    }

    fun setMacroPinMode(macroId: Long, mode: PinMode) {
        OverlayPinStore.setMode(PinTarget.Macro, macroId, mode)
    }

    fun setComboPinMode(comboId: Long, mode: PinMode) {
        OverlayPinStore.setMode(PinTarget.Combo, comboId, mode)
    }

    fun saveCombo(id: Long?, name: String, items: List<ComboItem>) {
        OverlayPinStore.saveCombo(id, name, items)
        _ui.update { it.copy(ok = true, message = "已保存组合「$name」") }
    }

    fun deleteCombo(id: Long) {
        OverlayPinStore.deleteCombo(id)
    }

    fun phraseOf(macroId: Long): String =
        aliases.value.firstOrNull { it.macroId == macroId }?.phrase.orEmpty()

    fun savePhrase(macroId: Long, phrase: String) {
        container.setVoicePhrase(macroId, phrase) { ok, msg ->
            _ui.update { it.copy(ok = ok, message = msg, pendingPhraseConfirm = null) }
        }
    }

    fun exportOne(macroId: Long, uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            _ui.update { it.copy(busy = true) }
            val result = MacroTransferManager.exportToUri(appContext, setOf(macroId), uri)
            _ui.update {
                it.copy(busy = false, ok = result.ok, message = result.message)
            }
        }
    }

    fun importFromUri(uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            _ui.update { it.copy(busy = true) }
            val result = MacroTransferManager.importFiles(appContext, listOf(uri), targetMacroId = null)
            val importedId = OverlayStore.macros.value.maxByOrNull { it.createdAt }?.macroId
            val name = importedId?.let { id -> OverlayStore.macros.value.firstOrNull { it.macroId == id }?.name }
            if (result.ok && importedId != null && !name.isNullOrBlank()) {
                container.preloadNewMacro(importedId, name)
                _ui.update {
                    it.copy(
                        busy = false,
                        ok = true,
                        message = result.message,
                        pendingPhraseConfirm = importedId to name,
                    )
                }
            } else {
                _ui.update {
                    it.copy(busy = false, ok = result.ok, message = result.message)
                }
            }
        }
    }

    fun dismissPhraseConfirm(skip: Boolean) {
        val pending = _ui.value.pendingPhraseConfirm
        if (skip || pending == null) {
            _ui.update { it.copy(pendingPhraseConfirm = null) }
            return
        }
        savePhrase(pending.first, pending.second)
    }
}
