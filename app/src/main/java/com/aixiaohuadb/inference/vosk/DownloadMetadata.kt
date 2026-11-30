package com.aixiaohuadb.inference.vosk

enum class DownloadState {
    IDLE,
    PROBING,
    DOWNLOADING,
    MERGING,
    COMPLETED,
    PAUSED,
    FAILED,
    CANCELLED,
}

/**
 * 断点续传元数据（纯 Kotlin 编解码，便于单测）。
 *
 * 只保存恢复所需的最小信息：服务端标识、总量、分片大小、每片已下载字节、当前状态。
 * 不含音频、路径外信息或凭据。
 */
data class DownloadMetadata(
    val url: String,
    val dirName: String,
    val etag: String?,
    val lastModified: String?,
    val totalBytes: Long,
    val chunkSize: Long,
    val chunkBytes: LongArray,
    val state: DownloadState,
) {
    val downloadedBytes: Long get() = chunkBytes.sum()
    val chunkCount: Int get() = chunkBytes.size
    val isComplete: Boolean get() = totalBytes > 0 && downloadedBytes >= totalBytes

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is DownloadMetadata) return false
        return url == other.url && dirName == other.dirName && etag == other.etag &&
            lastModified == other.lastModified && totalBytes == other.totalBytes &&
            chunkSize == other.chunkSize && chunkBytes.contentEquals(other.chunkBytes) && state == other.state
    }

    override fun hashCode(): Int {
        var result = url.hashCode()
        result = 31 * result + dirName.hashCode()
        result = 31 * result + (etag?.hashCode() ?: 0)
        result = 31 * result + (lastModified?.hashCode() ?: 0)
        result = 31 * result + totalBytes.hashCode()
        result = 31 * result + chunkSize.hashCode()
        result = 31 * result + chunkBytes.contentHashCode()
        result = 31 * result + state.hashCode()
        return result
    }
}

/** RS/US 分隔的纯文本编解码；控制字符清洗避免串字段。 */
object DownloadMetadataCodec {
    private const val FS = '\u001E'
    private const val RS = '\u001F'

    private fun clean(s: String): String = s
        .replace(FS, ' ').replace(RS, ' ').replace('\n', ' ').replace('\r', ' ')

    fun encode(m: DownloadMetadata): String = listOf(
        m.url, m.dirName, m.etag ?: "", m.lastModified ?: "",
        m.totalBytes.toString(), m.chunkSize.toString(),
        m.chunkBytes.joinToString(","), m.state.name,
    ).joinToString(RS.toString()) { clean(it) }

    fun decode(raw: String): DownloadMetadata? {
        val p = raw.split(RS)
        if (p.size != 8) return null
        return runCatching {
            DownloadMetadata(
                url = p[0],
                dirName = p[1],
                etag = p[2].ifBlank { null },
                lastModified = p[3].ifBlank { null },
                totalBytes = p[4].toLong(),
                chunkSize = p[5].toLong(),
                chunkBytes = if (p[6].isBlank()) LongArray(0)
                else p[6].split(",").map { it.toLong() }.toLongArray(),
                state = DownloadState.valueOf(p[7]),
            )
        }.getOrNull()?.takeIf { it.totalBytes > 0 && it.chunkSize > 0 }
    }
}

/** 聚合进度快照，供 UI 展示。 */
data class DownloadProgress(
    val state: DownloadState,
    val downloadedBytes: Long,
    val totalBytes: Long,
    val chunkCount: Int,
    val message: String = "",
) {
    val fraction: Float
        get() = if (totalBytes > 0) (downloadedBytes.toFloat() / totalBytes).coerceIn(0f, 1f) else 0f
    val isActive: Boolean
        get() = state == DownloadState.PROBING || state == DownloadState.DOWNLOADING ||
            state == DownloadState.MERGING
}
