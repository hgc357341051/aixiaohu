package com.aixiaohuadb.ui.backup

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aixiaohuadb.service.BackupManager
import com.aixiaohuadb.service.BackupOperationResult
import com.aixiaohuadb.service.BackupImportInfo
import com.aixiaohuadb.service.BackupSettingsStore
import com.aixiaohuadb.service.WebDavConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class BackupUiState(
    val busy: Boolean = false,
    val ok: Boolean? = null,
    val message: String = "",
    val details: List<BackupImportInfo> = emptyList(),
    val exportPath: String? = null,
    /** 选位置导出返回的 content Uri；分享时优先用它，兼容旧内部文件路径。 */
    val exportUri: String? = null,
    val config: WebDavConfig = WebDavConfig(),
)

/** 设置页「脚本备份」ViewModels：所有耗时操作在 IO 线程，结果统一回写页面状态。 */
class BackupViewModel(private val context: Context) : ViewModel() {
    private val _ui = MutableStateFlow(BackupUiState())
    val ui: StateFlow<BackupUiState> = _ui.asStateFlow()

    init {
        viewModelScope.launch(Dispatchers.IO) {
            val config = runCatching { BackupSettingsStore.load(context) }.getOrDefault(WebDavConfig())
            _ui.update { it.copy(config = config) }
        }
    }

    fun updateConfig(config: WebDavConfig) = _ui.update { it.copy(config = config) }

    fun saveConfig() = viewModelScope.launch(Dispatchers.IO) {
        val config = _ui.value.config
        runCatching { BackupSettingsStore.save(context, config) }
            .onSuccess { _ui.update { it.copy(ok = true, message = "WebDAV 配置已保存") } }
            .onFailure { _ui.update { it.copy(ok = false, message = "保存失败：${it.message}") } }
    }

    fun export() = runOperation("导出") { BackupManager.export(context) }

    /** 用户选定保存位置后的整包导出。 */
    fun exportToUri(uri: Uri) = runOperation("导出") { BackupManager.exportToUri(context, uri) }

    fun import(uris: List<Uri>) = runOperation("导入") { BackupManager.importFiles(context, uris) }

    fun webdavBackup() = runOperation("WebDAV 备份") { BackupManager.webdavBackup(context, _ui.value.config) }

    fun webdavRestore(apply: Boolean) = runOperation(if (apply) "WebDAV 还原" else "WebDAV 校验") {
        BackupManager.webdavRestore(context, _ui.value.config, apply)
    }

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
                    details = result.imports,
                    exportPath = export?.path?.takeIf { it.isNotBlank() } ?: current.exportPath,
                    exportUri = export?.uri ?: current.exportUri,
                )
            }
        }
    }
}
