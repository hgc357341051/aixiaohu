package com.aixiaohuadb.service

import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import com.aixiaohuadb.domain.macro.MacroAdapter
import com.aixiaohuadb.domain.macro.MacroDocument
import com.aixiaohuadb.domain.macro.ScreenSpec
import com.aixiaohuadb.exec.MacroKeyBindings
import com.aixiaohuadb.exec.MacroKeyTrigger
import com.aixiaohuadb.monitor.Diagnostics
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 宏级导出/导入业务层。
 *
 * 与整包备份的区别：导出文件只含选中的宏，导入时不会覆盖无关宏。
 * 目标宏 id 冲突时自动分配新 id，并把按键绑定一起重映射，避免“导入把别的宏冲掉”。
 */
object MacroTransferManager {
    suspend fun export(context: Context, macroIds: Set<Long>): BackupOperationResult = safeCall("导出宏") {
        val (text, docs, bindings) = encodeSelected(macroIds)
        val name = "macro-${stamp()}.json"
        val target = File(BackupAccess.exportDir(context.applicationContext), name)
        BackupAccess.writeAtomic(target, text)
        Diagnostics.record(
            "macro_transfer",
            "export_ok",
            "macros=${docs.size} bindings=${bindings.targets.size}",
        )
        BackupOperationResult(
            ok = true,
            message = "已导出 ${docs.size} 个宏、${bindings.targets.size} 个按键绑定",
            exports = listOf(BackupExportInfo(name, target.absolutePath, BackupCounts(0, docs.size))),
        )
    }

    /** 用户在系统「保存到」界面选定 Uri 后写出宏级包；与内部目录导出共用同一份编码。 */
    suspend fun exportToUri(context: Context, macroIds: Set<Long>, uri: Uri): BackupOperationResult = safeCall("导出宏") {
        val appContext = context.applicationContext
        val (text, docs, bindings) = encodeSelected(macroIds)
        BackupAccess.writeToUri(appContext, uri, text)
        val name = uri.lastPathSegment ?: "macro.json"
        Diagnostics.record(
            "macro_transfer",
            "export_uri_ok",
            "macros=${docs.size} bindings=${bindings.targets.size}",
        )
        BackupOperationResult(
            ok = true,
            message = "已导出 ${docs.size} 个宏、${bindings.targets.size} 个按键绑定到所选位置",
            exports = listOf(
                BackupExportInfo(name, "", BackupCounts(0, docs.size), uri = uri.toString()),
            ),
        )
    }

    /** 宏级编码唯一真源：选中宏存在性校验、序列化、按键绑定裁剪都在这里。 */
    private fun encodeSelected(
        macroIds: Set<Long>,
    ): Triple<String, List<MacroDocument>, MacroKeyBindings> {
        if (macroIds.isEmpty()) throw BackupException("未选择要导出的宏")
        val all = OverlayStore.macros.value
        val selected = all.filter { it.macroId in macroIds }
        if (selected.isEmpty()) throw BackupException("选中的宏不存在")
        val docs = selected.map { it.toDocument() }
        val bindings = OverlayStore.keyBindings.value.filterTo(selected.map { it.macroId }.toSet())
        val text = MacroTransferCodec.encode(docs, bindings, System.currentTimeMillis(), deviceName())
        return Triple(text, docs, bindings)
    }

    /**
     * [targetMacroId] 非空时，把传输包中的唯一宏导入到该宏（保留 id 与按钮位置）；
     * 为空时按新宏导入，id 冲突自动重分配。多文件先全部校验，任一失败整体取消。
     */
    suspend fun importFiles(
        context: Context,
        uris: List<Uri>,
        targetMacroId: Long? = null,
    ): BackupOperationResult = safeCall("导入宏") {
        if (uris.isEmpty()) throw BackupException("未选择宏文件")
        val appContext = context.applicationContext
        val validated = mutableListOf<Pair<String, MacroTransferBundle>>()
        val details = mutableListOf<BackupImportInfo>()

        uris.forEachIndexed { index, uri ->
            val name = displayName(appContext, uri, index)
            runCatching {
                val bytes = appContext.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                    ?: throw BackupException("无法读取文件")
                val target = File(BackupAccess.importDir(appContext), "macro-import-${stamp()}-$index.json")
                BackupAccess.writeAtomic(target, bytes)
                val bundle = MacroTransferCodec.decode(target.readText(Charsets.UTF_8))
                if (targetMacroId != null && bundle.macros.size != 1) {
                    throw BackupException("导入到指定宏时，每个文件只能包含 1 个宏")
                }
                bundle to BackupCounts(0, bundle.macros.size)
            }.onSuccess { (bundle, counts) ->
                validated += name to bundle
                details += BackupImportInfo(name = name, counts = counts)
            }.onFailure { failure ->
                details += BackupImportInfo(name = name, error = failure.message ?: "未知错误")
            }
        }

        val firstError = details.firstOrNull { it.error != null }
        if (firstError != null) {
            Diagnostics.record("macro_transfer", "import_rejected", firstError.error?.take(80).orEmpty())
            return@safeCall BackupOperationResult(
                ok = false,
                message = "批量导入已取消：${firstError.name} · ${firstError.error}",
                imports = details,
            )
        }

        val usedIds = OverlayStore.macros.value.map { it.macroId }.toMutableSet()
        val remappedBindings = LinkedHashMap<MacroKeyTrigger, Long>()
        var importedCount = 0
        val importedMacros = mutableListOf<ImportedMacroRef>()

        validated.forEach { (fileName, bundle) ->
            bundle.macros.forEach { doc ->
                val originalId = doc.id.toLong()
                val finalId = if (targetMacroId != null) {
                    targetMacroId
                } else {
                    allocateId(originalId, usedIds)
                }
                val steps = MacroAdapter.toExecSteps(doc)
                if (targetMacroId != null) {
                    OverlayStore.replaceImportedMacro(finalId, doc.name, steps, doc.enabled)
                } else {
                    OverlayStore.addImportedMacro(
                        MacroConfig(
                            macroId = finalId,
                            name = doc.name,
                            steps = steps,
                            enabled = doc.enabled,
                            createdAt = doc.createdAt,
                        ),
                    )
                }
                bundle.keyBindings.targets.forEach { (trigger, boundId) ->
                    if (boundId == originalId) remappedBindings[trigger] = finalId
                }
                importedMacros += ImportedMacroRef(finalId, doc.name, fileName)
                importedCount++
            }
        }

        OverlayStore.mergeKeyBindings(remappedBindings)
        OverlayStore.persistNow()
        OverlayStore.ensureServicesRunning()
        val appliedName = validated.last().first
        details[details.lastIndex] = details.last().copy(applied = true)
        Diagnostics.record("macro_transfer", "import_ok", "files=${validated.size} macros=$importedCount")
        BackupOperationResult(
            ok = true,
            message = "已校验 ${validated.size} 个文件，导入 $importedCount 个宏；最终文件：$appliedName",
            imports = details,
            importedMacros = importedMacros,
        )
    }

    private fun MacroConfig.toDocument(): MacroDocument {
        val now = System.currentTimeMillis()
        return MacroDocument(
            id = macroId.toString(),
            name = name,
            createdAt = createdAt.takeIf { it > 0L } ?: now,
            updatedAt = now,
            enabled = enabled,
            screen = ScreenSpec(MacroAdapter.BASE_WIDTH, MacroAdapter.BASE_HEIGHT, 0),
            steps = MacroAdapter.fromExecSteps(steps),
        )
    }

    private fun allocateId(preferred: Long, usedIds: MutableSet<Long>): Long {
        val candidate = if (preferred >= MacroConfig.MACRO_ID_BASE && preferred !in usedIds) {
            preferred
        } else {
            nextMacroId(usedIds)
        }
        usedIds += candidate
        return candidate
    }

    private suspend fun safeCall(
        action: String,
        block: suspend () -> BackupOperationResult,
    ): BackupOperationResult = runCatching { block() }.getOrElse { failure ->
        val message = failure.message?.takeIf { it.isNotBlank() } ?: "未知错误"
        Diagnostics.record("macro_transfer", "failed", "$action: ${message.take(70)}")
        BackupOperationResult(ok = false, message = "${action}失败：$message")
    }

    private fun deviceName(): String = listOf(Build.MANUFACTURER, Build.MODEL)
        .filter { it.isNotBlank() }
        .joinToString("/")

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
    }.getOrNull()?.takeIf { it.isNotBlank() } ?: "宏文件-${index + 1}"

    private fun stamp(): String =
        SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
}
