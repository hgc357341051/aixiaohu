package com.aixiaohuadb.inference.vosk

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadMetadataTest {
    private fun meta(state: DownloadState = DownloadState.DOWNLOADING) = DownloadMetadata(
        url = "https://alphacephei.com/vosk/models/vosk-model-small-cn-0.22.zip",
        dirName = "vosk-model-small-cn-0.22",
        etag = "\"626ecdbc-29dd782\"",
        lastModified = "Wed, 01 Jan 2025 00:00:00 GMT",
        totalBytes = 43898754L,
        chunkSize = 4L * 1024 * 1024,
        chunkBytes = longArrayOf(4194304L, 2097152L, 0L),
        state = state,
    )

    @Test
    fun `round trip keeps all fields`() {
        val original = meta()
        val decoded = DownloadMetadataCodec.decode(DownloadMetadataCodec.encode(original))
        assertEquals(original, decoded)
    }

    @Test
    fun `downloaded bytes aggregate across chunks`() {
        assertEquals(4194304L + 2097152L, meta().downloadedBytes)
        assertEquals(3, meta().chunkCount)
    }

    @Test
    fun `completion detected when bytes reach total`() {
        val complete = meta(DownloadState.COMPLETED).copy(
            chunkBytes = longArrayOf(43898754L),
        )
        assertTrue(complete.isComplete)
        assertFalse(meta().isComplete)
    }

    @Test
    fun `malformed payloads are rejected`() {
        assertNull(DownloadMetadataCodec.decode("not,enough,fields"))
        assertNull(DownloadMetadataCodec.decode("bad|url|dir|etag|lm|abc|chunk|state"))
    }

    @Test
    fun `control chars are sanitized to prevent field injection`() {
        val evil = meta().copy(etag = "a\u001Fb")
        val decoded = DownloadMetadataCodec.decode(DownloadMetadataCodec.encode(evil))
        assertEquals("a b", decoded?.etag)
    }

    @Test
    fun `progress fraction is bounded`() {
        val p = DownloadProgress(DownloadState.DOWNLOADING, 50L, 100L, 4)
        assertEquals(0.5f, p.fraction, 0.0001f)
        val over = DownloadProgress(DownloadState.DOWNLOADING, 200L, 100L, 4)
        assertEquals(1f, over.fraction, 0.0001f)
        assertTrue(p.isActive)
    }

    private fun assertFalse(value: Boolean) = org.junit.Assert.assertFalse(value)
}
