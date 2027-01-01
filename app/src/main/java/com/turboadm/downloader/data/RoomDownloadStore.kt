package com.turboadm.downloader.data

import com.turboadm.downloader.data.db.DownloadChunkEntity
import com.turboadm.downloader.data.db.DownloadDao
import com.turboadm.downloader.data.db.DownloadTaskEntity
import com.turboadm.downloader.data.model.ChunkStatus
import com.turboadm.downloader.data.model.DownloadChunk
import com.turboadm.downloader.data.model.DownloadStatus
import com.turboadm.downloader.data.model.DownloadTask
import com.turboadm.downloader.data.model.DownloadTaskBundle
import com.turboadm.downloader.engine.DownloadStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

class RoomDownloadStore(
    private val dao: DownloadDao
) : DownloadStore {

    override fun observeAllTasks(): Flow<List<DownloadTaskBundle>> =
        dao.observeAllTasksWithChunks().map { list -> list.map { it.toDomain() } }

    override suspend fun getTaskBundle(taskId: Long): DownloadTaskBundle? =
        dao.getTaskWithChunks(taskId)?.toDomain()

    override suspend fun getTask(taskId: Long): DownloadTask? =
        dao.getTaskById(taskId)?.toDomain()

    override suspend fun getTasksByStatuses(statuses: List<DownloadStatus>): List<DownloadTask> =
        dao.getTasksByStatuses(statuses).map { it.toDomain() }

    override suspend fun insertTask(task: DownloadTask): Long =
        dao.insertTask(DownloadTaskEntity.fromDomain(task))

    override suspend fun updateTask(task: DownloadTask) {
        dao.updateTask(DownloadTaskEntity.fromDomain(task))
    }

    override suspend fun updateTaskStatus(
        taskId: Long,
        status: DownloadStatus,
        errorMessage: String?
    ) {
        dao.updateTaskStatus(
            taskId = taskId,
            status = status,
            errorMessage = errorMessage,
            updatedAt = System.currentTimeMillis()
        )
    }

    override suspend fun updateTaskDownloadedBytes(taskId: Long, downloadedBytes: Long) {
        dao.updateTaskDownloadedBytes(
            taskId = taskId,
            downloadedBytes = downloadedBytes,
            updatedAt = System.currentTimeMillis()
        )
    }

    override suspend fun replaceChunks(taskId: Long, chunks: List<DownloadChunk>) {
        dao.replaceChunksForTask(
            taskId = taskId,
            chunks = chunks.map { DownloadChunkEntity.fromDomain(it) }
        )
    }

    override suspend fun updateChunkProgress(
        taskId: Long,
        chunkIndex: Int,
        downloadedBytes: Long,
        status: ChunkStatus
    ) {
        dao.updateChunkProgress(
            taskId = taskId,
            chunkIndex = chunkIndex,
            downloadedBytes = downloadedBytes,
            status = status
        )
    }

    override suspend fun deleteTask(taskId: Long) {
        dao.deleteTaskById(taskId)
    }
}
