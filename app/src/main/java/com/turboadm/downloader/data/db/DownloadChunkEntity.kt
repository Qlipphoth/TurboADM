package com.turboadm.downloader.data.db

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.turboadm.downloader.data.model.ChunkStatus
import com.turboadm.downloader.data.model.DownloadChunk

@Entity(
    tableName = "download_chunks",
    foreignKeys = [
        ForeignKey(
            entity = DownloadTaskEntity::class,
            parentColumns = ["id"],
            childColumns = ["taskId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["taskId"]),
        Index(value = ["taskId", "chunkIndex"], unique = true)
    ]
)
data class DownloadChunkEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val taskId: Long,
    val chunkIndex: Int,
    val startByte: Long,
    val endByte: Long,
    val downloadedBytes: Long,
    val status: ChunkStatus
) {
    fun toDomain(): DownloadChunk = DownloadChunk(
        id = id,
        taskId = taskId,
        chunkIndex = chunkIndex,
        startByte = startByte,
        endByte = endByte,
        downloadedBytes = downloadedBytes,
        status = status
    )

    companion object {
        fun fromDomain(chunk: DownloadChunk): DownloadChunkEntity = DownloadChunkEntity(
            id = chunk.id,
            taskId = chunk.taskId,
            chunkIndex = chunk.chunkIndex,
            startByte = chunk.startByte,
            endByte = chunk.endByte,
            downloadedBytes = chunk.downloadedBytes,
            status = chunk.status
        )
    }
}
