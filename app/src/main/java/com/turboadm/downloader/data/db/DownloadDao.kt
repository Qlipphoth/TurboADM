package com.turboadm.downloader.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import com.turboadm.downloader.data.model.ChunkStatus
import com.turboadm.downloader.data.model.DownloadStatus
import kotlinx.coroutines.flow.Flow

@Dao
interface DownloadDao {

    @Transaction
    @Query("SELECT * FROM download_tasks ORDER BY createdAt DESC")
    fun observeAllTasksWithChunks(): Flow<List<DownloadTaskWithChunks>>

    @Transaction
    @Query("SELECT * FROM download_tasks WHERE id = :taskId")
    suspend fun getTaskWithChunks(taskId: Long): DownloadTaskWithChunks?

    @Query("SELECT * FROM download_tasks WHERE id = :taskId")
    suspend fun getTaskById(taskId: Long): DownloadTaskEntity?

    @Query("SELECT * FROM download_tasks WHERE status IN (:statuses)")
    suspend fun getTasksByStatuses(statuses: List<DownloadStatus>): List<DownloadTaskEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertTask(task: DownloadTaskEntity): Long

    @Update
    suspend fun updateTask(task: DownloadTaskEntity)

    @Query(
        "UPDATE download_tasks SET status = :status, errorMessage = :errorMessage, updatedAt = :updatedAt WHERE id = :taskId"
    )
    suspend fun updateTaskStatus(
        taskId: Long,
        status: DownloadStatus,
        errorMessage: String?,
        updatedAt: Long
    )

    @Query(
        "UPDATE download_tasks SET downloadedBytes = :downloadedBytes, updatedAt = :updatedAt WHERE id = :taskId"
    )
    suspend fun updateTaskDownloadedBytes(taskId: Long, downloadedBytes: Long, updatedAt: Long)

    @Query("DELETE FROM download_tasks WHERE id = :taskId")
    suspend fun deleteTaskById(taskId: Long)

    @Query("SELECT * FROM download_chunks WHERE taskId = :taskId ORDER BY chunkIndex ASC")
    suspend fun getChunksForTask(taskId: Long): List<DownloadChunkEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertChunks(chunks: List<DownloadChunkEntity>)

    @Query("DELETE FROM download_chunks WHERE taskId = :taskId")
    suspend fun deleteChunksForTask(taskId: Long)

    @Transaction
    suspend fun replaceChunksForTask(taskId: Long, chunks: List<DownloadChunkEntity>) {
        deleteChunksForTask(taskId)
        insertChunks(chunks)
    }

    @Query(
        "UPDATE download_chunks SET downloadedBytes = :downloadedBytes, status = :status WHERE taskId = :taskId AND chunkIndex = :chunkIndex"
    )
    suspend fun updateChunkProgress(
        taskId: Long,
        chunkIndex: Int,
        downloadedBytes: Long,
        status: ChunkStatus
    )
}
