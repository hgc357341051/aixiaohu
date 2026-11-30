package com.aixiaohuadb.ui.macros

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aixiaohuadb.exec.MacroKeyTrigger
import com.aixiaohuadb.service.BackupManager
import com.aixiaohuadb.service.BackupOperationResult
import com.aixiaohuadb.service.BackupSettingsStore
import com.aixiaohuadb.service.MacroTransferManager
import com.aixiaohuadb.service.OverlayStore
import com.aixiaohuadb.service.WebDavConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class MacroLibraryUiState(
    val busy: Boolean = false,
    val ok: Boolean? = null,
    val message: String = "",
    val selected: Set<Long> = emptySet(),
    val currentMacroId: Long? = null,
    /** 非空表示本次导入替换该宏；为空表示按新宏导入。 */
    val importTargetMacroId: Long? = null,
    val exportPath: String? = null,
    /** 选位置导出返回的 content Uri；分享时优先用它，兼容旧内部文件路径。 */
    val exportUri: String? = null,
    val config: WebDavConfig = WebDavConfig(),
)

/** 待写出的导出意图：UI 先弹系统「保存到」，拿到 Uri 后再交给 VM 执行。 */
private sealed interface PendingExport {
    data class Macros(val ids: Set<Long>) : PendingExport
    data object Bundle : PendingExport
}

/** 独立宏列表页的数据源：多选导出、定向导入、整包备份、WebDAV 与按键绑定。 */
class MacroLibraryViewModel(private val context: Context) : ViewModel() {
    private val appContext = context.applicationContext
    private val _ui = MutableStateFlow(MacroLibraryUiState())
    val ui: StateFlow<MacroLibraryUiState> = _ui.asStateFlow()

    val macros = OverlayStore.macros
    val keyBindings = OverlayStore.keyBindings
    val overlayEnabled = OverlayStore.overlayEnabled

    private var pendingExport: PendingExport? = null

    init {
        refreshConfig()
    }

    fun refreshConfig() = viewModelScope.launch(Dispatchers.IO) {
        val config = runCatching { BackupSettingsStore.load(appContext) }.getOrDefault(WebDavConfig())
        _ui.update { it.copy(config = config) }
    }

    fun isWebDavConfigured(): Boolean = _ui.value.config.url.isNotBlank()

    fun setCurrent(macroId: Long) = _ui.update { it.copy(currentMacroId = macroId) }

    fun toggleSelected(macroId: Long) = _ui.update { state ->
        val next = if (macroId in state.selected) state.selected - macroId else state.selected + macroId
        state.copy(selected = next, currentMacroId = macroId)
    }

    fun selectAll(ids: List<Long>) = _ui.update { it.copy(selected = ids.toSet()) }

    fun clearSelection() = _ui.update { it.copy(selected = emptySet()) }

    fun setMacroEnabled(macroId: Long, enabled: Boolean) {
        OverlayStore.setMacroEnabled(macroId, enabled)
        _ui.update { it.copy(ok = true, message = if (enabled) "宏已启用" else "宏已停用") }
    }

    fun setKeyBinding(trigger: MacroKeyTrigger, macroId: Long?) {
        OverlayStore.setKeyBinding(trigger, macroId)
        _ui.update {
            it.copy(
                ok = true,
                message = if (macroId == null) "${trigger.label} 已取消绑定" else "${trigger.label} 已绑定整条宏",
            )
        }
    }

    fun beginImport(targetMacroId: Long? = null) = _ui.update { it.copy(importTargetMacroId = targetMacroId) }

    // ---------------- 导出：准备意图 → 系统选位置 → 写 Uri ----------------

    /** 准备「导出所选」；无勾选时不弹保存界面，直接给出提示。返回是否可继续。 */
    fun prepareExportSelected(): Boolean {
        val ids = _ui.value.selected
        if (ids.isEmpty()) {
            _ui.update { it.copy(ok = false, message = "请先勾选要导出的宏") }
            return false
        }
        pendingExport = PendingExport.Macros(ids)
        return true
    }

    fun prepareExportCurrent(): Boolean {
        val id = _ui.value.currentMacroId ?: macros.value.firstOrNull()?.macroId
        if (id == null) {
            _ui.update { it.copy(ok = false, message = "还没有可导出的宏") }
            return false
        }
        pendingExport = PendingExport.Macros(setOf(id))
        return true
    }

    fun prepareExportOne(macroId: Long): Boolean {
        pendingExport = PendingExport.Macros(setOf(macroId))
        return true
    }

    fun prepareBundleExport() {
        pendingExport = PendingExport.Bundle
    }

    /** 依当前意图给系统「保存到」界面一个建议文件名。 */
    fun suggestExportName(): String {
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        return if (pendingExport is PendingExport.Bundle) "backup-$stamp.json" else "macro-$stamp.json"
    }

    /** 用户在系统保存界面选定位置后调用；意图缺失时静默返回，避免误写。 */
    fun exportToUri(uri: Uri) {
        val intent = pendingExport ?: return
        pendingExport = null
        val action = if (intent is PendingExport.Bundle) "整包备份" else "导出宏"
        val block: suspend () -> BackupOperationResult = when (intent) {
            is PendingExport.Macros -> { { MacroTransferManager.exportToUri(appContext, intent.ids, uri) } }
            PendingExport.Bundle -> { { BackupManager.exportToUri(appContext, uri) } }
        }
        runOperation(action, block)
    }

    fun import(uris: List<Uri>) {
        val target = _ui.value.importTargetMacroId
        runOperation("导入宏") { MacroTransferManager.importFiles(appContext, uris, target) }
        _ui.update { it.copy(importTargetMacroId = null) }
    }

    fun webdavBackup() = runOperation("WebDAV 备份") {
        BackupManager.webdavBackup(appContext, _ui.value.config)
    }

    fun setOverlayEnabled(enabled: Boolean) = OverlayStore.setOverlayEnabled(enabled)

    private fun runOperation(action: String, block: suspend () -> BackupOperationResult) {
        if (_ui.value.busy) return
        viewModelScope.launch(Dispatchers.IO) {
            _ui.update { it.copy(busy = true) }
            val result = runCatching { block() }.getOrElse {
                BackupOperationResult(ok = false, message = "${action}失败：${it.message ?: "未知错误"}")
            }
            _ui.update { current ->
                val export = result.exports.firstOrNull()
                current.copy(
                    busy = false,
                    ok = result.ok,
                    message = result.message,
                    exportPath = export?.path?.takeIf { it.isNotBlank() } ?: current.exportPath,
                    exportUri = export?.uri ?: current.exportUri,
                )
            }
        }
    }
}
