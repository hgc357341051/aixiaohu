package com.aixiaohuadb.inference.vosk

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadPlannerTest {
    @Test
    fun `splits evenly`() {
        val chunks = DownloadPlanner.plan(10L, 5L)
        assertEquals(2, chunks.size)
        assertEquals(0L to 4L, chunks[0].start to chunks[0].end)
        assertEquals(5L to 9L, chunks[1].start to chunks[1].end)
    }

    @Test
    fun `last chunk takes remainder`() {
        val chunks = DownloadPlanner.plan(10L, 4L)
        assertEquals(listOf(4L, 4L, 2L), chunks.map { it.length })
        assertEquals(9L, chunks.last().end)
    }

    @Test
    fun `chunk larger than total degrades to single`() {
        val chunks = DownloadPlanner.plan(3L, 100L)
        assertEquals(1, chunks.size)
        assertEquals(3L, chunks.first().length)
    }

    @Test
    fun `rejects invalid inputs`() {
        assertFalse(runCatching { DownloadPlanner.plan(0L, 4L) }.isSuccess)
        assertFalse(runCatching { DownloadPlanner.plan(10L, 0L) }.isSuccess)
    }

    @Test
    fun `chunks cover whole file without gaps`() {
        val chunks = DownloadPlanner.plan(43898754L, 4L * 1024 * 1024)
        assertEquals(0L, chunks.first().start)
        assertEquals(43898753L, chunks.last().end)
        chunks.zipWithNext().forEach { (a, b) -> assertEquals(a.end + 1, b.start) }
        assertEquals(43898754L, chunks.sumOf { it.length })
    }
}
