package com.turboadm.downloader.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChunkPlannerAndProberTest {

    @Test
    fun `planChunks splits evenly with remainder distributed across first chunks`() {
        val chunks = ChunkPlanner.planChunks(
            taskId = 1L,
            totalBytes = 10_003L,
            supportsRange = true,
            requestedThreads = 4,
            minChunkBytes = 1_000L
        )

        assertEquals(4, chunks.size)
        assertEquals(0L, chunks[0].startByte)
        assertEquals(2_500L, chunks[0].endByte) // 2501 bytes
        assertEquals(2_501L, chunks[1].startByte)
        assertEquals(5_001L, chunks[1].endByte) // 2501 bytes
        assertEquals(5_002L, chunks[2].startByte)
        assertEquals(7_502L, chunks[2].endByte) // 2501 bytes
        assertEquals(7_503L, chunks[3].startByte)
        assertEquals(10_002L, chunks[3].endByte) // 2500 bytes

        val totalPlanned = chunks.sumOf { it.totalBytes }
        assertEquals(10_003L, totalPlanned)
    }

    @Test
    fun `planChunks falls back to single chunk when server does not support ranges`() {
        val chunks = ChunkPlanner.planChunks(
            taskId = 2L,
            totalBytes = 5_000_000L,
            supportsRange = false,
            requestedThreads = 8
        )

        assertEquals(1, chunks.size)
        assertEquals(0L, chunks[0].startByte)
        assertEquals(4_999_999L, chunks[0].endByte)
    }

    @Test
    fun `planChunks handles unknown content length`() {
        val chunks = ChunkPlanner.planChunks(
            taskId = 3L,
            totalBytes = -1L,
            supportsRange = false,
            requestedThreads = 8
        )

        assertEquals(1, chunks.size)
        assertEquals(0L, chunks[0].startByte)
        assertEquals(-1L, chunks[0].endByte)
        assertEquals(-1L, chunks[0].totalBytes)
    }

    @Test
    fun `parseContentDispositionFileName decodes RFC 5987 UTF-8 and quoted filenames`() {
        val rfc5987 = "attachment; filename=\"fallback.zip\"; filename*=UTF-8''%E6%B5%8B%E8%AF%95%E6%96%87%E4%BB%B6.zip"
        assertEquals("测试文件.zip", HttpProber.parseContentDispositionFileName(rfc5987))

        val quoted = "attachment; filename=\"archive_2026.tar.gz\""
        assertEquals("archive_2026.tar.gz", HttpProber.parseContentDispositionFileName(quoted))
    }

    @Test
    fun `parseContentRangeTotal extracts total bytes`() {
        assertEquals(123456L, HttpProber.parseContentRangeTotal("bytes 0-0/123456"))
        assertEquals(null, HttpProber.parseContentRangeTotal("bytes 0-0/*"))
    }

    @Test
    fun `sanitizeFileName strips dangerous path characters`() {
        val sanitized = HttpProber.sanitizeFileName("../etc/passwd?a=1:2*3")
        assertTrue(!sanitized.contains("/"))
        assertTrue(!sanitized.contains(".."))
        assertTrue(!sanitized.contains(":"))
    }
}
