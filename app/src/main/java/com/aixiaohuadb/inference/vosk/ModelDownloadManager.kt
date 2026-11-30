package com.aixiaohuadb.inference.vosk

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.cancellation.CancellationException
import kotlin.coroutines.coroutineContext

/**
 * 内置自动多线程下载器。
 *
 * - HEAD 探测 Content-Length / ETag / Last-Modified / Accept-Ranges；
 * - 按 [DownloadPlanner] 分片，多协程并发写 .part-N；
 * - 每片字节数落盘到元数据，支持断点续传；
 * - 暂停/恢复/取消/重试；进度聚合为 [DownloadProgress]；
 * - 全部完成后按序合并为 ZIP，交给 [VoskModelInstaller] 校验并安装。
 *
 * SAF 手动导入仍保留为兜底（见 AppContainer.installVoskModel）。
 */
class ModelDownloadManager(
    private val context: Context,
    private val installer: VoskModelInstaller,
) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val stateMutex = Mutex()
    private val metaFileLock = Any()

    private var job: Job? = null
    private var meta: DownloadMetadata? = null
    private val downloaded = AtomicLong(0L)
    @Volatile private var pauseRequested = false

    private val _progress = MutableStateFlow(DownloadProgress(DownloadState.IDLE, 0L, 0L, 0))
    val progress: StateFlow<DownloadProgress> = _progress.asStateFlow()

    /** 下载根目录：app 私有目录，不写入外部存储。 */
    private fun downloadRoot(dirName: String): File = File(appContext.filesDir, "vosk-download-$dirName")
    private fun metaFile(dirName: String): File = File(downloadRoot(dirName), "meta.json")
    private fun partFile(dirName: String, index: Int): File = File(downloadRoot(dirName), "part-$index")
    private fun mergedZip(dirName: String): File = File(downloadRoot(dirName), "model.zip")

    fun status(dirName: String): DownloadMetadata? = metaFile(dirName).takeIf { it.isFile }
        ?.let { runCatching { DownloadMetadataCodec.decode(it.readText(Charsets.UTF_8)) }.getOrNull() }

    /** 启动或续传下载；重复调用先取消在途任务。 */
    fun start(url: String, dirName: String, chunkSize: Long = DEFAULT_CHUNK_SIZE) {
        pauseRequested = false
        cancelInternal(preserve = true, state = DownloadState.IDLE)
        job = scope.launch {
            runCatching { run(url, dirName, chunkSize) }
                .onFailure { t ->
                    if (t is CancellationException) return@onFailure
                    publish(DownloadState.FAILED, message = t.message ?: "下载失败")
                }
        }
    }

    fun pause() {
        pauseRequested = true
        job?.cancel()
        job = null
        val snapshot = meta
        if (snapshot == null) {
            _progress.value = DownloadProgress(DownloadState.PAUSED, downloaded.get(), 0L, 0, "已暂停")
            return
        }
        val actualBytes = DownloadPlanner.plan(snapshot.totalBytes, snapshot.chunkSize)
            .map { chunk ->
                partFile(snapshot.dirName, chunk.index).let { f ->
                    if (f.isFile) f.length().coerceAtMost(chunk.length) else 0L
                }
            }
            .toLongArray()
        val paused = snapshot.copy(chunkBytes = actualBytes, state = DownloadState.PAUSED)
        meta = paused
        save(paused)
        downloaded.set(actualBytes.sum())
        _progress.value = DownloadProgress(
            DownloadState.PAUSED, actualBytes.sum(), snapshot.totalBytes,
            snapshot.chunkCount, "已暂停",
        )
    }

    fun resume() {
        val snapshot = meta ?: return
        if (snapshot.state != DownloadState.PAUSED && snapshot.state != DownloadState.FAILED) return
        start(snapshot.url, snapshot.dirName, snapshot.chunkSize)
    }

    fun cancel() {
        cancelInternal(preserve = false, state = DownloadState.CANCELLED)
    }

    fun retry() {
        val snapshot = meta
        if (snapshot != null) start(snapshot.url, snapshot.dirName, snapshot.chunkSize)
    }

    /** 合并分片并安装模型；成功后清理下载缓存。 */
    suspend fun installDownloaded(dirName: String): Result<VoskModelStatus> = withContext(Dispatchers.IO) {
        runCatching {
            val current = meta ?: status(dirName) ?: throw IllegalStateException("没有已完成的下载")
            check(current.isComplete) { "下载尚未完成" }
            val zip = mergedZip(dirName)
            mergeParts(current, zip)
            check(zip.length() == current.totalBytes) { "合并后大小校验失败" }
            // 先关闭语音并卸载已加载的 native 模型，避免替换文件时发生竞争。
            val result = installer.installLocalZip(zip, dirName)
            if (result.isSuccess) cleanDownload(dirName)
            result.getOrThrow()
        }
    }

    private suspend fun run(url: String, dirName: String, chunkSize: Long) {
        publish(DownloadState.PROBING, message = "正在探测模型文件…")
        val root = downloadRoot(dirName).apply { mkdirs() }
        val head = probe(url)
        if (!head.acceptRanges) {
            // 服务端不支持 Range：退化为单块，仍可下载但不具备分片续传能力。
            downloadSingle(url, dirName, head, root)
            return
        }
        val existing = loadCompatibleMeta(url, dirName, head)
        val effectiveChunk = existing?.chunkSize ?: chunkSize
        val chunks = DownloadPlanner.plan(head.totalBytes, effectiveChunk)
        val current = existing?.copy(state = DownloadState.DOWNLOADING)
            ?: DownloadMetadata(
                url = url, dirName = dirName, etag = head.etag, lastModified = head.lastModified,
                totalBytes = head.totalBytes, chunkSize = effectiveChunk,
                chunkBytes = LongArray(chunks.size), state = DownloadState.DOWNLOADING,
            )
        // 元数据里的分片数可能因服务端文件变化而失配，重建为空。
        val safeCurrent = if (current.chunkBytes.size == chunks.size) current else
            current.copy(chunkBytes = LongArray(chunks.size))
        // 以磁盘实际字节为权威基线：暂停时元数据可能尚未 flush，避免续传进度回退。
        val actualBytes = chunks.map { c ->
            partFile(dirName, c.index).let { f -> if (f.isFile) f.length().coerceAtMost(c.length) else 0L }
        }.toLongArray()
        val baseline = safeCurrent.copy(chunkBytes = actualBytes)
        meta = baseline
        save(baseline)
        downloaded.set(actualBytes.sum())
        publish(DownloadState.DOWNLOADING, actualBytes.sum(), baseline.totalBytes, baseline.chunkCount)

        withContext(Dispatchers.IO) {
            chunks.map { chunk ->
                async {
                    downloadChunk(url, dirName, chunk, baseline, head, root)
                }
            }.awaitAll()
        }
        coroutineContext.ensureActive()
        val done = safeCurrent.copy(
            chunkBytes = chunks.map { partFile(dirName, it.index).length() }.toLongArray(),
            state = DownloadState.COMPLETED,
        )
        save(done)
        meta = done
        publish(DownloadState.COMPLETED, done.downloadedBytes, done.totalBytes, done.chunkCount, "下载完成")
    }

    private suspend fun downloadSingle(
        url: String,
        dirName: String,
        head: HeadInfo,
        root: File,
    ) {
        val chunk = DownloadChunk(0, 0L, head.totalBytes - 1)
        val current = DownloadMetadata(
            url = url, dirName = dirName, etag = head.etag, lastModified = head.lastModified,
            totalBytes = head.totalBytes, chunkSize = head.totalBytes,
            chunkBytes = LongArray(1), state = DownloadState.DOWNLOADING,
        )
        meta = current
        downloaded.set(0L)
        publish(DownloadState.DOWNLOADING, 0L, head.totalBytes, 1)
        downloadChunk(url, dirName, chunk, current, head, root)
        val done = current.copy(
            chunkBytes = longArrayOf(partFile(dirName, 0).length()),
            state = DownloadState.COMPLETED,
        )
        save(done)
        meta = done
        publish(DownloadState.COMPLETED, done.downloadedBytes, done.totalBytes, 1, "下载完成")
    }

    private suspend fun downloadChunk(
        url: String,
        dirName: String,
        chunk: DownloadChunk,
        metadata: DownloadMetadata,
        head: HeadInfo,
        root: File,
    ) = withContext(Dispatchers.IO) {
        val part = partFile(dirName, chunk.index)
        var done = if (part.isFile) part.length().coerceAtMost(chunk.length) else 0L
        // 分片已完整：把元数据尚未计入的字节补进进度（断点续传）。
        if (done >= chunk.length) {
            val counted = metadata.chunkBytes.getOrNull(chunk.index) ?: 0L
            addDownloaded((done - counted).coerceAtLeast(0L))
            return@withContext
        }
        val from = chunk.start + done
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = true
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            setRequestProperty("Range", "bytes=$from-${chunk.end}")
            requestMethod = "GET"
        }
        try {
            val code = conn.responseCode
            if (code != HttpURLConnection.HTTP_PARTIAL && code != HttpURLConnection.HTTP_OK) {
                throw IllegalStateException("分片请求失败：HTTP $code")
            }
            conn.inputStream.use { input ->
                RandomAccessFile(part, "rw").use { raf ->
                    raf.seek(done)
                    val buffer = ByteArray(BUFFER_SIZE)
                    var lastSave = done
                    while (isActive) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        if (read == 0) { delay(1); continue }
                        raf.write(buffer, 0, read)
                        done += read
                        addDownloaded(read.toLong())
                        if (done - lastSave >= META_FLUSH_BYTES) {
                            updateChunkProgress(metadata, chunk.index, done)
                            lastSave = done
                        }
                    }
                    ensureActive()
                    if (done > lastSave) updateChunkProgress(metadata, chunk.index, done)
                }
            }
            check(done == chunk.length) { "分片 ${chunk.index} 大小不符：$done/${chunk.length}" }
        } finally {
            conn.disconnect()
        }
    }

    private suspend fun updateChunkProgress(metadata: DownloadMetadata, index: Int, bytes: Long) {
        stateMutex.withLock {
            if (pauseRequested) return@withLock
            val current = meta ?: return@withLock
            if (index !in current.chunkBytes.indices) return@withLock
            val next = current.chunkBytes.copyOf().also { it[index] = bytes }
            val updated = current.copy(chunkBytes = next)
            meta = updated
            save(updated)
        }
        publishProgress()
    }

    private fun save(metadata: DownloadMetadata) {
        synchronized(metaFileLock) {
            val file = metaFile(metadata.dirName)
            file.parentFile?.mkdirs()
            file.writeText(DownloadMetadataCodec.encode(metadata), Charsets.UTF_8)
        }
    }

    private fun loadCompatibleMeta(url: String, dirName: String, head: HeadInfo): DownloadMetadata? {
        val cached = status(dirName) ?: return null
        if (cached.url != url || cached.totalBytes != head.totalBytes) return null
        if (cached.etag != null && head.etag != null && cached.etag != head.etag) return null
        if (cached.lastModified != null && head.lastModified != null && cached.lastModified != head.lastModified) return null
        return cached
    }

    private suspend fun probe(url: String): HeadInfo = withContext(Dispatchers.IO) {
        val head = (URL(url).openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = true
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            requestMethod = "HEAD"
        }
        try {
            val code = head.responseCode
            if (code !in 200..299) throw IllegalStateException("探测失败：HTTP $code")
            val length = head.contentLengthLong
            check(length > 0) { "模型文件大小未知" }
            val ranges = head.getHeaderField("Accept-Ranges")?.contains("bytes", ignoreCase = true) == true
            HeadInfo(length, head.getHeaderField("ETag"), head.getHeaderField("Last-Modified"), ranges)
        } finally {
            head.disconnect()
        }
    }

    private suspend fun mergeParts(metadata: DownloadMetadata, target: File) = withContext(Dispatchers.IO) {
        target.parentFile?.mkdirs()
        FileOutputStream(target, false).use { out ->
            val buffer = ByteArray(BUFFER_SIZE)
            for (index in metadata.chunkBytes.indices) {
                val part = partFile(metadata.dirName, index)
                check(part.isFile) { "缺少分片 $index" }
                part.inputStream().use { input ->
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        out.write(buffer, 0, read)
                    }
                }
            }
        }
    }

    private fun cleanDownload(dirName: String) {
        val root = downloadRoot(dirName)
        root.listFiles()?.forEach { it.delete() }
        root.delete()
        meta = null
        downloaded.set(0L)
    }

    private fun cancelInternal(preserve: Boolean, state: DownloadState) {
        pauseRequested = false
        job?.cancel()
        job = null
        if (!preserve) {
            meta?.let { cleanDownload(it.dirName) }
            meta = null
        }
        downloaded.set(0L)
        _progress.value = DownloadProgress(state, 0L, 0L, 0)
    }

    private fun addDownloaded(delta: Long) {
        downloaded.addAndGet(delta)
        publishProgress()
    }

    private fun publish(state: DownloadState, bytes: Long = downloaded.get(), total: Long = meta?.totalBytes ?: 0L, chunks: Int = meta?.chunkCount ?: 0, message: String = "") {
        _progress.value = DownloadProgress(state, bytes, total, chunks, message)
    }

    private fun publishProgress() {
        val snapshot = meta
        val value = _progress.value
        if (value.state != DownloadState.DOWNLOADING) return
        _progress.value = value.copy(
            downloadedBytes = downloaded.get(),
            totalBytes = snapshot?.totalBytes ?: value.totalBytes,
            chunkCount = snapshot?.chunkCount ?: value.chunkCount,
        )
    }

    private data class HeadInfo(
        val totalBytes: Long,
        val etag: String?,
        val lastModified: String?,
        val acceptRanges: Boolean,
    )

    companion object {
        const val DEFAULT_CHUNK_SIZE = 4L * 1024 * 1024
        const val DEFAULT_MODEL_URL = "https://alphacephei.com/vosk/models/vosk-model-small-cn-0.22.zip"
        private const val BUFFER_SIZE = 64 * 1024
        private const val CONNECT_TIMEOUT_MS = 20_000
        private const val READ_TIMEOUT_MS = 30_000
        private const val META_FLUSH_BYTES = 512L * 1024
    }
}
