package com.turboadm.downloader.data.db

import androidx.room.TypeConverter
import com.turboadm.downloader.data.model.ChunkStatus
import com.turboadm.downloader.data.model.DownloadStatus

class DownloadConverters {
    @TypeConverter
    fun fromDownloadStatus(status: DownloadStatus): String = status.name

    @TypeConverter
    fun toDownloadStatus(value: String): DownloadStatus =
        runCatching { DownloadStatus.valueOf(value) }.getOrDefault(DownloadStatus.FAILED)

    @TypeConverter
    fun fromChunkStatus(status: ChunkStatus): String = status.name

    @TypeConverter
    fun toChunkStatus(value: String): ChunkStatus =
        runCatching { ChunkStatus.valueOf(value) }.getOrDefault(ChunkStatus.PENDING)
}
