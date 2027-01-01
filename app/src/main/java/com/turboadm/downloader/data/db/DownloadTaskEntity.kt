package com.turboadm.downloader.data.db

import androidx.room.Entity
import androidx.room.PrimaryKey
import com.turboadm.downloader.data.model.DownloadStatus
import com.turboadm.downloader.data.model.DownloadTask

@Entity(tableName = "download_tasks")
data class DownloadTaskEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val url: String,
    val resolvedUrl: String,
    val fileName: String,
    val savePath: String,
    val mimeType: String?,
    val totalBytes: Long,
    val downloadedBytes: Long,
    val supportsRange: Boolean,
    val etag: String?,
    val lastModified: String?,
    val threadCount: Int,
    val status: DownloadStatus,
    val errorMessage: String?,
    val retryCount: Int,
    val maxRetries: Int,
    val customHeadersRaw: String,
    val createdAt: Long,
    val updatedAt: Long
) {
    fun toDomain(): DownloadTask = DownloadTask(
        id = id,
        url = url,
        resolvedUrl = resolvedUrl,
        fileName = fileName,
        savePath = savePath,
        mimeType = mimeType,
        totalBytes = totalBytes,
        downloadedBytes = downloadedBytes,
        supportsRange = supportsRange,
        etag = etag,
        lastModified = lastModified,
        threadCount = threadCount,
        status = status,
        errorMessage = errorMessage,
        retryCount = retryCount,
        maxRetries = maxRetries,
        customHeaders = HeaderCodec.decode(customHeadersRaw),
        createdAt = createdAt,
        updatedAt = updatedAt
    )

    companion object {
        fun fromDomain(task: DownloadTask): DownloadTaskEntity = DownloadTaskEntity(
            id = task.id,
            url = task.url,
            resolvedUrl = task.resolvedUrl,
            fileName = task.fileName,
            savePath = task.savePath,
            mimeType = task.mimeType,
            totalBytes = task.totalBytes,
            downloadedBytes = task.downloadedBytes,
            supportsRange = task.supportsRange,
            etag = task.etag,
            lastModified = task.lastModified,
            threadCount = task.threadCount,
            status = task.status,
            errorMessage = task.errorMessage,
            retryCount = task.retryCount,
            maxRetries = task.maxRetries,
            customHeadersRaw = HeaderCodec.encode(task.customHeaders),
            createdAt = task.createdAt,
            updatedAt = task.updatedAt
        )
    }
}

internal object HeaderCodec {
    private const val LINE_SEP = "\n"
    private const val KV_SEP = ": "

    fun encode(headers: Map<String, String>): String {
        if (headers.isEmpty()) return ""
        return headers.entries.joinToString(LINE_SEP) { (k, v) ->
            "${k.trim().replace("\n", "")}$KV_SEP${v.trim().replace("\n", "")}"
        }
    }

    fun decode(raw: String): Map<String, String> {
        if (raw.isBlank()) return emptyMap()
        return buildMap {
            raw.lineSequence().forEach { line ->
                val idx = line.indexOf(':')
                if (idx > 0) {
                    val key = line.substring(0, idx).trim()
                    val value = line.substring(idx + 1).trim()
                    if (key.isNotEmpty()) {
                        put(key, value)
                    }
                }
            }
        }
    }
}
