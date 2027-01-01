package com.turboadm.downloader.engine

import com.turboadm.downloader.data.model.ChunkStatus
import com.turboadm.downloader.data.model.DownloadChunk
import com.turboadm.downloader.data.model.DownloadStatus
import com.turboadm.downloader.data.model.DownloadTask
import com.turboadm.downloader.data.model.DownloadTaskBundle
import kotlinx.coroutines.flow.Flow

interface DownloadStore {
    fun observeAllTasks(): Flow<List<DownloadTaskBundle>>
    suspend fun getTaskBundle(taskId: Long): DownloadTaskBundle?
    suspend fun getTask(taskId: Long): DownloadTask?
    suspend fun getTasksByStatuses(statuses: List<DownloadStatus>): List<DownloadTask>
    suspend fun insertTask(task: DownloadTask): Long
    suspend fun updateTask(task: DownloadTask)
    suspend fun updateTaskStatus(taskId: Long, status: DownloadStatus, errorMessage: String?)
    suspend fun updateTaskDownloadedBytes(taskId: Long, downloadedBytes: Long)
    suspend fun replaceChunks(taskId: Long, chunks: List<DownloadChunk>)
    suspend fun updateChunkProgress(
        taskId: Long,
        chunkIndex: Int,
        downloadedBytes: Long,
        status: ChunkStatus
    )
    suspend fun deleteTask(taskId: Long)
}
