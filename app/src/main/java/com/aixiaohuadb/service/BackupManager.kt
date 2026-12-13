package com.aixiaohuadb.service

import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import com.aixiaohuadb.monitor.Diagnostics
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 备份操作失败的用户可读原因；不把底层堆栈暴露给 UI。 */
class BackupException(message: String, cause: Throwable? = null) : Exception(message, cause)

data class BackupCounts(val widgets: Int, val macros: Int)

data class BackupExportInfo(
    val name: String,
    val path: String,
    val counts: BackupCounts,
    /** SAF「选位置导出」时为该 content Uri；内部目录导出为空。 */
    val uri: String? = null,
)

data class BackupImportInfo(
    val name: String,
    val counts: BackupCounts? = null,
    val error: String? = null,
    val applied: Boolean = false,
)

/** 导入的单个宏及其来源名称，供红脚本语音别名预加载使用。 */
data class ImportedMacroRef(
    val macroId: Long,
    val docName: String,
    val fileName: String,
)

data class BackupOperationResult(
    val ok: Boolean,
    val message: String,
    val exports: List<BackupExportInfo> = emptyList(),
    val imports: List<BackupImportInfo> = emptyList(),
    /** 宏级导入成功时回填；整包/失败导入为空。 */
    val importedMacros: List<ImportedMacroRef> = emptyList(),
)

/** App 内置脚本备份业务层：导出、多文件导入、WebDAV 备份与还原。 */
object BackupManager {
    suspend fun export(context: Context): BackupOperationResult = safeCall("导出") {
        val info = exportInternal(context.applicationContext)
        Diagnostics.record("backup", "export_ok", "widgets=${info.counts.widgets} macros=${info.counts.macros}")
        BackupOperationResult(
            ok = true,
            message = "已导出 ${info.counts.macros} 个宏、${info.counts.widgets} 个按钮",
            exports = listOf(info),
        )
    }

    /** 用户在系统「保存到」界面选定 Uri 后写出整包；与内部目录导出共用同一份编码。 */
    suspend fun exportToUri(context: Context, uri: Uri): BackupOperationResult = safeCall("导出") {
        val appContext = context.applicationContext
        val (text, counts) = encodeBackup(appContext)
        BackupAccess.writeToUri(appContext, uri, text)
        val name = uri.lastPathSegment ?: "backup.json"
        Diagnostics.record("backup", "export_uri_ok", "widgets=${counts.widgets} macros=${counts.macros}")
        BackupOperationResult(
            ok = true,
            message = "已导出 ${counts.macros} 个宏、${counts.widgets} 个按钮到所选位置",
            exports = listOf(BackupExportInfo(name = name, path = "", counts = counts, uri = uri.toString())),
        )
    }

    /**
     * 多选导入：先全部解码校验，任一失败则完全不改动当前状态；
     * 全部通过时按选择顺序恢复，最后一个备份包生效（整包格式无法按宏合并）。
     */
    suspend fun importFiles(context: Context, uris: List<Uri>): BackupOperationResult = safeCall("导入") {
        if (uris.isEmpty()) throw BackupException("未选择备份文件")
        val appContext = context.applicationContext
        val validated = mutableListOf<Pair<String, OverlayBackupSnapshot>>()
        val details = mutableListOf<BackupImportInfo>()

        uris.forEachIndexed { index, uri ->
            val name = displayName(appContext, uri, index)
            runCatching {
                val bytes = appContext.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                    ?: throw BackupException("无法读取文件")
                val target = File(BackupAccess.importDir(appContext), "import-${stamp()}-$index.json")
                BackupAccess.writeAtomic(target, bytes)
                val snapshot = OverlayBackupCodec.decode(target.readText(Charsets.UTF_8))
                snapshot to BackupCounts(snapshot.widgets.size, snapshot.macros.size)
            }.onSuccess { (snapshot, counts) ->
                validated += name to snapshot
                details += BackupImportInfo(name = name, counts = counts)
            }.onFailure { failure ->
                details += BackupImportInfo(
                    name = name,
                    error = failure.message ?: "未知错误",
                )
            }
        }

        val firstError = details.firstOrNull { it.error != null }
        if (firstError != null) {
            Diagnostics.record("backup", "import_rejected", firstError.error?.take(80).orEmpty())
            return@safeCall BackupOperationResult(
                ok = false,
                message = "批量导入已取消：${firstError.name} · ${firstError.error}",
                imports = details,
            )
        }

        val finalSnapshot = validated.last().second
        applySnapshot(appContext, finalSnapshot)
        val appliedName = validated.last().first
        details[details.lastIndex] = details.last().copy(applied = true)
        Diagnostics.record(
            "backup",
            "import_ok",
            "files=${validated.size} widgets=${finalSnapshot.widgets.size} macros=${finalSnapshot.macros.size}",
        )
        BackupOperationResult(
            ok = true,
            message = "已校验 ${validated.size} 个备份包，最终恢复：$appliedName",
            imports = details,
        )
    }

    suspend fun webdavBackup(context: Context, config: WebDavConfig): BackupOperationResult = safeCall("WebDAV 备份") {
        val appContext = context.applicationContext
        val exported = exportInternal(appContext)
        val bytes = File(exported.path).readBytes()
        val client = WebDavClient(config)
        client.ensureCollection()
        val remoteName = client.resolvedName(config.remoteName)
        client.put(remoteName, bytes)
        Diagnostics.record("backup", "webdav_backup_ok", "remote=${safeRemoteName(remoteName)} bytes=${bytes.size}")
        BackupOperationResult(
            ok = true,
            message = "已备份到 WebDAV：$remoteName",
            exports = listOf(exported),
        )
    }

    suspend fun webdavRestore(
        context: Context,
        config: WebDavConfig,
        apply: Boolean,
    ): BackupOperationResult = safeCall(if (apply) "WebDAV 还原" else "WebDAV 校验") {
        val appContext = context.applicationContext
        val client = WebDavClient(config)
        val remoteName = client.resolvedName(config.remoteName)
        val bytes = client.get(remoteName)
        val target = File(BackupAccess.importDir(appContext), "webdav-${stamp()}.json")
        BackupAccess.writeAtomic(target, bytes)
        val snapshot = OverlayBackupCodec.decode(target.readText(Charsets.UTF_8))
        val counts = BackupCounts(snapshot.widgets.size, snapshot.macros.size)
        if (apply) {
            applySnapshot(appContext, snapshot)
            Diagnostics.record("backup", "webdav_restore_ok", "widgets=${counts.widgets} macros=${counts.macros}")
        } else {
            Diagnostics.record("backup", "webdav_verify_ok", "widgets=${counts.widgets} macros=${counts.macros}")
        }
        BackupOperationResult(
            ok = true,
            message = if (apply) {
                "已从 WebDAV 恢复 ${counts.macros} 个宏、${counts.widgets} 个按钮"
            } else {
                "远端备份校验通过：${counts.macros} 个宏、${counts.widgets} 个按钮"
            },
            imports = listOf(
                BackupImportInfo(name = remoteName, counts = counts, applied = apply),
            ),
        )
    }

    private suspend fun safeCall(action: String, block: suspend () -> BackupOperationResult): BackupOperationResult =
        runCatching { block() }.getOrElse { failure ->
            val message = failure.message?.takeIf { it.isNotBlank() } ?: "未知错误"
            Diagnostics.record("backup", "${action.lowercase(Locale.US)}_failed", message.take(80))
            BackupOperationResult(ok = false, message = "${action}失败：$message")
        }

    private fun exportInternal(context: Context): BackupExportInfo {
        val (text, counts) = encodeBackup(context)
        val name = "backup-${stamp()}.json"
        val target = File(BackupAccess.exportDir(context), name)
        BackupAccess.writeAtomic(target, text)
        return BackupExportInfo(name = name, path = target.absolutePath, counts = counts)
    }

    /** 整包编码唯一真源：内部落盘与选位置导出共用，保证格式与 checksum 完全一致。 */
    private fun encodeBackup(context: Context): Pair<String, BackupCounts> {
        val snapshot = OverlayStore.snapshotForBackup()
        val device = listOf(Build.MANUFACTURER, Build.MODEL)
            .filter { it.isNotBlank() }
            .joinToString("/")
        val text = OverlayBackupCodec.encode(snapshot, System.currentTimeMillis(), device)
        return text to BackupCounts(snapshot.widgets.size, snapshot.macros.size)
    }

    private suspend fun applySnapshot(context: Context, snapshot: OverlayBackupSnapshot) {
        OverlayStore.replaceFromBackup(snapshot)
        OverlayStore.persistNow()
        // 恢复 live HUD：pins / combos / Orb prefs；总开关以 snapshot.overlayEnabled 为准。
        val pinPrefs = snapshot.pinPrefs.copy(
            masterEnabled = snapshot.overlayEnabled,
            migratedLegacy = true,
        )
        com.aixiaohuadb.overlay.OverlayPinStore.replaceFromBackup(
            com.aixiaohuadb.overlay.OverlayPinBackupSnapshot(
                pins = snapshot.pins,
                combos = snapshot.combos,
                prefs = pinPrefs,
            ),
        )
    }

    private fun displayName(context: Context, uri: Uri, index: Int): String = runCatching {
        val cursor = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
        cursor?.use {
            if (it.moveToFirst()) {
                val column = it.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (column >= 0) it.getString(column) else null
            } else {
                null
            }
        }
    }.getOrNull()?.takeIf { it.isNotBlank() } ?: "备份文件-${index + 1}"

    private fun stamp(): String =
        SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())

    /** 日志只保留文件名，避免把带签名的远端 URL 写入诊断。 */
    private fun safeRemoteName(name: String): String = name.substringAfterLast('/')
}
