package com.turboadm.downloader.data.model

data class DownloadTask(
    val id: Long = 0L,
    val url: String,
    val resolvedUrl: String = url,
    val fileName: String,
    val savePath: String,
    val mimeType: String? = null,
    val totalBytes: Long = -1L,
    val downloadedBytes: Long = 0L,
    val supportsRange: Boolean = false,
    val etag: String? = null,
    val lastModified: String? = null,
    val threadCount: Int = DEFAULT_THREADS,
    val status: DownloadStatus = DownloadStatus.QUEUED,
    val errorMessage: String? = null,
    val retryCount: Int = 0,
    val maxRetries: Int = DEFAULT_MAX_RETRIES,
    val customHeaders: Map<String, String> = emptyMap(),
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
) {
    val progress: Float
        get() = if (totalBytes > 0L) {
            (downloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
        } else {
            0f
        }

    companion object {
        const val DEFAULT_THREADS = 8
        const val MAX_THREADS = 16
        const val MIN_THREADS = 1
        const val DEFAULT_MAX_RETRIES = 3
    }
}

data class DownloadChunk(
    val id: Long = 0L,
    val taskId: Long,
    val chunkIndex: Int,
    val startByte: Long,
    val endByte: Long, // inclusive; -1 when total length is unknown
    val downloadedBytes: Long = 0L,
    val status: ChunkStatus = ChunkStatus.PENDING
) {
    val totalBytes: Long
        get() = if (endByte >= startByte) (endByte - startByte + 1L) else -1L

    val currentOffset: Long
        get() = startByte + downloadedBytes

    val isComplete: Boolean
        get() = status == ChunkStatus.COMPLETED ||
            (totalBytes > 0L && downloadedBytes >= totalBytes)

    val progress: Float
        get() = if (totalBytes > 0L) {
            (downloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
        } else {
            if (status == ChunkStatus.COMPLETED) 1f else 0f
        }
}

data class DownloadTaskBundle(
    val task: DownloadTask,
    val chunks: List<DownloadChunk>
)

data class TaskRuntimeMetrics(
    val taskId: Long,
    val speedBytesPerSec: Long = 0L,
    val etaSeconds: Long? = null,
    val activeThreads: Int = 0,
    val liveDownloadedBytes: Long = 0L,
    val liveChunkDownloaded: Map<Int, Long> = emptyMap()
)

data class ProbeResult(
    val resolvedUrl: String,
    val contentLength: Long,
    val supportsRange: Boolean,
    val etag: String?,
    val lastModified: String?,
    val mimeType: String?,
    val suggestedFileName: String
)

data class DownloadSettings(
    val defaultThreads: Int = DownloadTask.DEFAULT_THREADS,
    val maxConcurrentTasks: Int = 3,
    val maxRetries: Int = DownloadTask.DEFAULT_MAX_RETRIES,
    val wifiOnly: Boolean = false
)
