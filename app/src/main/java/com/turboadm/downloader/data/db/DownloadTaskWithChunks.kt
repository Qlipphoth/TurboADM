package com.turboadm.downloader.data.db

import androidx.room.Embedded
import androidx.room.Relation
import com.turboadm.downloader.data.model.DownloadTaskBundle

data class DownloadTaskWithChunks(
    @Embedded
    val task: DownloadTaskEntity,
    @Relation(
        parentColumn = "id",
        entityColumn = "taskId"
    )
    val chunks: List<DownloadChunkEntity>
) {
    fun toDomain(): DownloadTaskBundle = DownloadTaskBundle(
        task = task.toDomain(),
        chunks = chunks.sortedBy { it.chunkIndex }.map { it.toDomain() }
    )
}
