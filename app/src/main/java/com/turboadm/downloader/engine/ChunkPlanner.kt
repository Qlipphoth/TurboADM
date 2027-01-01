package com.turboadm.downloader.engine

import com.turboadm.downloader.data.model.ChunkStatus
import com.turboadm.downloader.data.model.DownloadChunk
import com.turboadm.downloader.data.model.DownloadTask
import kotlin.math.max
import kotlin.math.min

object ChunkPlanner {
    const val DEFAULT_MIN_CHUNK_BYTES = 256L * 1024L // 256 KB

    /**
     * Splits a download into disjoint byte ranges.
     * - If range requests are unsupported or totalBytes <= 0, returns a single stream chunk.
     * - Caps actual chunk count so each chunk is at least [minChunkBytes] bytes.
     */
    fun planChunks(
        taskId: Long,
        totalBytes: Long,
        supportsRange: Boolean,
        requestedThreads: Int,
        minChunkBytes: Long = DEFAULT_MIN_CHUNK_BYTES
    ): List<DownloadChunk> {
        if (!supportsRange || totalBytes <= 0L) {
            val endByte = if (totalBytes > 0L) totalBytes - 1L else -1L
            return listOf(
                DownloadChunk(
                    taskId = taskId,
                    chunkIndex = 0,
                    startByte = 0L,
                    endByte = endByte,
                    downloadedBytes = 0L,
                    status = ChunkStatus.PENDING
                )
            )
        }

        val clampedThreads = requestedThreads.coerceIn(
            DownloadTask.MIN_THREADS,
            DownloadTask.MAX_THREADS
        )
        val safeMinChunk = max(1L, minChunkBytes)
        val maxUsefulChunks = max(1L, totalBytes / safeMinChunk).toInt()
        val chunkCount = min(clampedThreads, maxUsefulChunks)

        if (chunkCount <= 1) {
            return listOf(
                DownloadChunk(
                    taskId = taskId,
                    chunkIndex = 0,
                    startByte = 0L,
                    endByte = totalBytes - 1L,
                    downloadedBytes = 0L,
                    status = ChunkStatus.PENDING
                )
            )
        }

        val baseSize = totalBytes / chunkCount
        val remainder = totalBytes % chunkCount

        val chunks = ArrayList<DownloadChunk>(chunkCount)
        var cursor = 0L
        for (index in 0 until chunkCount) {
            val size = baseSize + if (index < remainder) 1L else 0L
            val start = cursor
            val end = cursor + size - 1L
            chunks.add(
                DownloadChunk(
                    taskId = taskId,
                    chunkIndex = index,
                    startByte = start,
                    endByte = end,
                    downloadedBytes = 0L,
                    status = ChunkStatus.PENDING
                )
            )
            cursor = end + 1L
        }
        return chunks
    }
}
