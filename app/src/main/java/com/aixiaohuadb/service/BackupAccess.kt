package com.aixiaohuadb.service

import android.content.Context
import java.io.File

/** App 内置备份文件目录：导出、导入与 WebDAV 下载都落在这里，不依赖任何外部脚本。 */
object BackupAccess {
    private const val DIR_NAME = "backups"

    fun root(context: Context): File =
        context.getExternalFilesDir(DIR_NAME) ?: File(context.filesDir, DIR_NAME)

    fun exportDir(context: Context): File = File(root(context), "export").also { it.mkdirs() }

    fun importDir(context: Context): File = File(root(context), "import").also { it.mkdirs() }

    /** 先写临时文件再替换，避免中途失败留下半个备份包。 */
    fun writeAtomic(target: File, text: String) = writeAtomic(target, text.toByteArray(Charsets.UTF_8))

    fun writeAtomic(target: File, data: ByteArray) {
        target.parentFile?.mkdirs()
        val temp = File(target.parentFile, "${target.name}.tmp")
        temp.writeBytes(data)
        if (target.exists() && !target.delete()) {
            throw IllegalStateException("无法覆盖旧文件：${target.name}")
        }
        if (!temp.renameTo(target)) {
            throw IllegalStateException("无法写入文件：${target.name}")
        }
    }
}
