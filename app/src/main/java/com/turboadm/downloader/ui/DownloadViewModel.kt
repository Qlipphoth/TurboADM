package com.turboadm.downloader.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.turboadm.downloader.TurboAdmApplication
import com.turboadm.downloader.data.SettingsRepository
import com.turboadm.downloader.data.model.DownloadChunk
import com.turboadm.downloader.data.model.DownloadSettings
import com.turboadm.downloader.data.model.DownloadStatus
import com.turboadm.downloader.data.model.DownloadTask
import com.turboadm.downloader.engine.DownloadEngine
import com.turboadm.downloader.engine.DownloadStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.File

enum class DownloadFilter(val label: String) {
    ALL("全部"),
    ACTIVE("下载中"),
    PAUSED("已暂停/失败"),
    COMPLETED("已完成")
}

data class DownloadTaskUiItem(
    val task: DownloadTask,
    val chunks: List<DownloadChunk>,
    val downloadedBytes: Long,
    val speedBytesPerSec: Long,
    val etaSeconds: Long?,
    val activeThreads: Int
) {
    val progress: Float
        get() = if (task.totalBytes > 0L) {
            (downloadedBytes.toFloat() / task.totalBytes.toFloat()).coerceIn(0f, 1f)
        } else if (task.status == DownloadStatus.COMPLETED) {
            1f
        } else {
            0f
        }
}

data class DownloadUiState(
    val items: List<DownloadTaskUiItem> = emptyList(),
    val selectedFilter: DownloadFilter = DownloadFilter.ALL,
    val allCount: Int = 0,
    val activeCount: Int = 0,
    val pausedCount: Int = 0,
    val completedCount: Int = 0,
    val totalSpeedBytesPerSec: Long = 0L,
    val settings: DownloadSettings = DownloadSettings(),
    val snackbarMessage: String? = null,
    val prefilledUrl: String? = null
)

class DownloadViewModel(
    private val store: DownloadStore,
    private val engine: DownloadEngine,
    private val settingsRepository: SettingsRepository,
    private val defaultSaveDir: File
) : ViewModel() {

    private val selectedFilter = MutableStateFlow(DownloadFilter.ALL)
    private val snackbarMessage = MutableStateFlow<String?>(null)
    private val prefilledUrl = MutableStateFlow<String?>(null)

    val uiState: StateFlow<DownloadUiState> = combine(
        store.observeAllTasks(),
        engine.metricsFlow,
        settingsRepository.settingsFlow,
        selectedFilter,
        combine(snackbarMessage, prefilledUrl) { msg, url -> msg to url }
    ) { bundles, metricsMap, settings, filter, (msg, sharedUrl) ->
        val allItems = bundles.map { bundle ->
            val runtime = metricsMap[bundle.task.id]
            val liveChunks = if (runtime != null) {
                bundle.chunks.map { chunk ->
                    val liveBytes = runtime.liveChunkDownloaded[chunk.chunkIndex]
                        ?: chunk.downloadedBytes
                    chunk.copy(downloadedBytes = liveBytes)
                }
            } else {
                bundle.chunks
            }
            val liveDownloaded = runtime?.liveDownloadedBytes ?: bundle.task.downloadedBytes
            DownloadTaskUiItem(
                task = bundle.task,
                chunks = liveChunks,
                downloadedBytes = liveDownloaded,
                speedBytesPerSec = runtime?.speedBytesPerSec ?: 0L,
                etaSeconds = runtime?.etaSeconds,
                activeThreads = runtime?.activeThreads ?: 0
            )
        }

        val activeItems = allItems.filter { it.task.status.isActive }
        val pausedItems = allItems.filter {
            it.task.status == DownloadStatus.PAUSED ||
                it.task.status == DownloadStatus.FAILED ||
                it.task.status == DownloadStatus.CANCELED
        }
        val completedItems = allItems.filter { it.task.status == DownloadStatus.COMPLETED }

        val filtered = when (filter) {
            DownloadFilter.ALL -> allItems
            DownloadFilter.ACTIVE -> activeItems
            DownloadFilter.PAUSED -> pausedItems
            DownloadFilter.COMPLETED -> completedItems
        }

        DownloadUiState(
            items = filtered,
            selectedFilter = filter,
            allCount = allItems.size,
            activeCount = activeItems.size,
            pausedCount = pausedItems.size,
            completedCount = completedItems.size,
            totalSpeedBytesPerSec = metricsMap.values.sumOf { it.speedBytesPerSec },
            settings = settings,
            snackbarMessage = msg,
            prefilledUrl = sharedUrl
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = DownloadUiState()
    )

    fun selectFilter(filter: DownloadFilter) {
        selectedFilter.value = filter
    }

    fun setPrefilledUrl(url: String?) {
        prefilledUrl.value = url
    }

    fun clearSnackbar() {
        snackbarMessage.value = null
    }

    fun addDownload(
        url: String,
        preferredFileName: String?,
        threadCount: Int,
        customHeaders: Map<String, String>
    ) {
        viewModelScope.launch {
            runCatching {
                val maxRetries = uiState.value.settings.maxRetries
                engine.enqueue(
                    url = url,
                    saveDir = defaultSaveDir,
                    preferredFileName = preferredFileName,
                    threadCount = threadCount,
                    maxRetries = maxRetries,
                    customHeaders = customHeaders,
                    autoStart = true
                )
            }.onSuccess {
                snackbarMessage.value = "已添加下载任务"
            }.onFailure { err ->
                snackbarMessage.value = err.message ?: "添加任务失败"
            }
        }
    }

    fun pause(taskId: Long) {
        viewModelScope.launch { engine.pause(taskId) }
    }

    fun resume(taskId: Long) {
        viewModelScope.launch { engine.resume(taskId) }
    }

    fun retry(taskId: Long) {
        viewModelScope.launch { engine.retry(taskId) }
    }

    fun pauseAll() {
        viewModelScope.launch {
            engine.pauseAll()
            snackbarMessage.value = "已暂停全部任务"
        }
    }

    fun resumeAll() {
        viewModelScope.launch {
            engine.resumeAll()
            snackbarMessage.value = "已继续全部可恢复任务"
        }
    }

    fun delete(taskId: Long, deleteFile: Boolean) {
        viewModelScope.launch {
            engine.delete(taskId, deleteFile)
            snackbarMessage.value = if (deleteFile) "已删除任务及本地文件" else "已移除下载记录"
        }
    }

    fun updateSettings(settings: DownloadSettings) {
        viewModelScope.launch {
            settingsRepository.updateSettings(settings)
            snackbarMessage.value = "设置已保存"
        }
    }

    class Factory(private val app: TurboAdmApplication) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return DownloadViewModel(
                store = app.downloadStore,
                engine = app.downloadEngine,
                settingsRepository = app.settingsRepository,
                defaultSaveDir = app.defaultDownloadDir
            ) as T
        }
    }
}
