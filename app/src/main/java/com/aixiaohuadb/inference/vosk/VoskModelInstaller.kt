package com.aixiaohuadb.inference.vosk

import android.content.Context
import android.net.Uri
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import java.util.zip.ZipInputStream

data class VoskModelStatus(
    val installed: Boolean,
    val dirName: String,
    val totalBytes: Long = 0L,
)

/** 本地模型安装：只接受用户主动选择的 ZIP，解压到 app 私有目录，不联网、不覆盖运行时外的文件。 */
class VoskModelInstaller(private val context: Context) {
    fun status(dirName: String): VoskModelStatus {
        val root = File(context.filesDir, dirName)
        if (!isUsable(root)) return VoskModelStatus(false, dirName)
        return VoskModelStatus(true, dirName, root.walkTopDown().filter { it.isFile }.sumOf { it.length() })
    }

    fun installZip(uri: Uri, dirName: String): Result<VoskModelStatus> = runCatching {
        val temp = File(context.filesDir, "vosk-install-${UUID.randomUUID()}")
        val destination = File(context.filesDir, dirName)
        temp.mkdirs()
        try {
            var files = 0
            var total = 0L
            context.contentResolver.openInputStream(uri).use { input ->
                requireNotNull(input) { "无法读取所选文件" }
                extract(input, temp) { read ->
                    total += read
                    require(total <= MAX_TOTAL_BYTES) { "模型包过大" }
                }.also { files = it }
            }
            require(files > 0) { "ZIP 中没有模型文件" }
            require(File(temp, "conf/model.conf").isFile) { "缺少 conf/model.conf" }
            require(File(temp, "am/final.mdl").isFile) { "缺少 am/final.mdl" }

            deleteRecursively(destination)
            require(temp.renameTo(destination)) { "模型落盘失败" }
            status(dirName)
        } finally {
            deleteRecursively(temp)
        }
    }

    /** 内置下载器使用：从已合并的本地 ZIP 安装，复用同一套解压与校验。 */
    fun installLocalZip(zip: File, dirName: String): Result<VoskModelStatus> = runCatching {
        require(zip.isFile) { "下载文件不存在" }
        val temp = File(context.filesDir, "vosk-install-${UUID.randomUUID()}")
        val destination = File(context.filesDir, dirName)
        temp.mkdirs()
        try {
            var files = 0
            var total = 0L
            zip.inputStream().use { input ->
                files = extract(input, temp) { read ->
                    total += read
                    require(total <= MAX_TOTAL_BYTES) { "模型包过大" }
                }
            }
            require(files > 0) { "ZIP 中没有模型文件" }
            require(File(temp, "conf/model.conf").isFile) { "缺少 conf/model.conf" }
            require(File(temp, "am/final.mdl").isFile) { "缺少 am/final.mdl" }

            deleteRecursively(destination)
            require(temp.renameTo(destination)) { "模型落盘失败" }
            status(dirName)
        } finally {
            deleteRecursively(temp)
        }
    }

    /** 解压到 [root]；[onBytes] 回调用于累计总量校验。返回写入的文件数。 */
    private fun extract(
        input: java.io.InputStream,
        root: File,
        onBytes: (Int) -> Unit,
    ): Int {
        var files = 0
        ZipInputStream(BufferedInputStream(input)).use { zip ->
            var entry = zip.nextEntry
            val stripRoot = entry?.name?.let { shouldStripRoot(it) } ?: false
            while (entry != null) {
                val relative = if (stripRoot) entry.name.substringAfter('/', "") else entry.name
                if (relative.isNotBlank() && !entry.isDirectory) {
                    val target = safeTarget(root, relative)
                    target.parentFile?.mkdirs()
                    var written = 0
                    FileOutputStream(target).use { out ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            val read = zip.read(buffer)
                            if (read < 0) break
                            written += read
                            require(written <= MAX_FILE_BYTES) { "单个模型文件过大" }
                            onBytes(read)
                            out.write(buffer, 0, read)
                        }
                    }
                    files++
                    require(files <= MAX_ENTRIES) { "模型文件数量过多" }
                }
                zip.closeEntry()
                entry = zip.nextEntry
            }
        }
        return files
    }

    private fun shouldStripRoot(firstEntry: String): Boolean {
        if (!firstEntry.contains('/')) return false
        val root = firstEntry.substringBefore('/')
        return root !in setOf("conf", "am", "graph", "ivector")
    }

    private fun safeTarget(root: File, relative: String): File {
        val target = File(root, relative).canonicalFile
        check(target.path.startsWith(root.canonicalFile.path + File.separator)) { "非法模型路径" }
        return target
    }

    private fun deleteRecursively(file: File) {
        if (!file.exists()) return
        if (file.isDirectory) file.listFiles()?.forEach(::deleteRecursively)
        file.delete()
    }

    companion object {
        private const val MAX_FILE_BYTES = 200L * 1024 * 1024
        private const val MAX_TOTAL_BYTES = 400L * 1024 * 1024
        private const val MAX_ENTRIES = 2000

        fun isUsable(root: File): Boolean =
            root.isDirectory &&
                File(root, "conf/model.conf").isFile &&
                File(root, "am/final.mdl").isFile
    }
}
