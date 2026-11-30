package com.aixiaohuadb.inference.vosk

/** 一个 HTTP Range 下载分片；区间为闭区间 [start, end]。 */
data class DownloadChunk(
    val index: Int,
    val start: Long,
    val end: Long,
) {
    val length: Long get() = end - start + 1
}

/**
 * 分片规划（纯 Kotlin）。
 * 最后一块自动收尾，不产生空片；chunkSize 大于总量时退化为单块下载。
 */
object DownloadPlanner {
    fun plan(totalBytes: Long, chunkSize: Long): List<DownloadChunk> {
        require(totalBytes > 0) { "文件长度必须为正" }
        require(chunkSize > 0) { "分片大小必须为正" }
        val size = chunkSize.coerceAtMost(totalBytes)
        val result = mutableListOf<DownloadChunk>()
        var start = 0L
        var index = 0
        while (start < totalBytes) {
            val end = minOf(start + size - 1, totalBytes - 1)
            result += DownloadChunk(index++, start, end)
            start = end + 1
        }
        return result
    }
}
