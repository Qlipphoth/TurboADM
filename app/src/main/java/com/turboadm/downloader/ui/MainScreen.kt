package com.turboadm.downloader.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PauseCircleOutline
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PlayCircleOutline
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.turboadm.downloader.data.model.DownloadStatus
import com.turboadm.downloader.ui.components.AddDownloadDialog
import com.turboadm.downloader.ui.components.ChunkProgressBar
import com.turboadm.downloader.ui.components.SettingsDialog
import com.turboadm.downloader.ui.components.TaskDetailSheet
import com.turboadm.downloader.ui.components.statusLabel
import com.turboadm.downloader.ui.theme.AmberPaused
import com.turboadm.downloader.ui.theme.CoralFailed
import com.turboadm.downloader.ui.theme.EmeraldCompleted

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(
    viewModel: DownloadViewModel,
    onOpenFile: (savePath: String, mimeType: String?) -> Unit
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }

    var showAddDialog by remember { mutableStateOf(false) }
    var showSettingsDialog by remember { mutableStateOf(false) }
    var inspectedTaskId by remember { mutableStateOf<Long?>(null) }

    LaunchedEffect(state.snackbarMessage) {
        val msg = state.snackbarMessage
        if (msg != null) {
            snackbarHostState.showSnackbar(msg)
            viewModel.clearSnackbar()
        }
    }

    LaunchedEffect(state.prefilledUrl) {
        if (!state.prefilledUrl.isNullOrBlank()) {
            showAddDialog = true
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = "TurboADM",
                            fontWeight = FontWeight.Bold
                        )
                        if (state.totalSpeedBytesPerSec > 0L) {
                            Spacer(modifier = Modifier.width(10.dp))
                            Surface(
                                color = MaterialTheme.colorScheme.primaryContainer,
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Text(
                                    text = Formatters.formatSpeed(state.totalSpeedBytesPerSec),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                )
                            }
                        }
                    }
                },
                actions = {
                    if (state.activeCount > 0) {
                        IconButton(onClick = { viewModel.pauseAll() }) {
                            Icon(Icons.Default.PauseCircleOutline, contentDescription = "全部暂停")
                        }
                    }
                    if (state.pausedCount > 0) {
                        IconButton(onClick = { viewModel.resumeAll() }) {
                            Icon(Icons.Default.PlayCircleOutline, contentDescription = "全部继续")
                        }
                    }
                    IconButton(onClick = { showSettingsDialog = true }) {
                        Icon(Icons.Default.Settings, contentDescription = "设置")
                    }
                }
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { showAddDialog = true },
                icon = { Icon(Icons.Default.Add, contentDescription = null) },
                text = { Text("新建下载") }
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            FilterTabRow(
                state = state,
                onSelect = viewModel::selectFilter
            )

            if (state.items.isEmpty()) {
                EmptyState(filter = state.selectedFilter)
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(
                        start = 16.dp,
                        end = 16.dp,
                        top = 8.dp,
                        bottom = 96.dp
                    ),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    items(items = state.items, key = { it.task.id }) { item ->
                        DownloadTaskCard(
                            item = item,
                            onClick = { inspectedTaskId = item.task.id },
                            onPause = { viewModel.pause(item.task.id) },
                            onResume = { viewModel.resume(item.task.id) },
                            onRetry = { viewModel.retry(item.task.id) },
                            onOpen = { onOpenFile(item.task.savePath, item.task.mimeType) },
                            onDelete = { viewModel.delete(item.task.id, deleteFile = false) }
                        )
                    }
                }
            }
        }
    }

    if (showAddDialog) {
        AddDownloadDialog(
            initialUrl = state.prefilledUrl.orEmpty(),
            defaultThreads = state.settings.defaultThreads,
            onDismiss = {
                showAddDialog = false
                viewModel.setPrefilledUrl(null)
            },
            onConfirm = { url, fileName, threads, headers ->
                viewModel.addDownload(url, fileName, threads, headers)
                showAddDialog = false
                viewModel.setPrefilledUrl(null)
            }
        )
    }

    if (showSettingsDialog) {
        SettingsDialog(
            currentSettings = state.settings,
            onDismiss = { showSettingsDialog = false },
            onSave = { updated ->
                viewModel.updateSettings(updated)
                showSettingsDialog = false
            }
        )
    }

    val inspectedItem = inspectedTaskId?.let { id ->
        state.items.firstOrNull { it.task.id == id }
    }
    if (inspectedItem != null) {
        TaskDetailSheet(
            item = inspectedItem,
            onDismiss = { inspectedTaskId = null },
            onOpenFile = onOpenFile,
            onDelete = { id, deleteFile -> viewModel.delete(id, deleteFile) }
        )
    }
}

@Composable
private fun FilterTabRow(
    state: DownloadUiState,
    onSelect: (DownloadFilter) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        val counts = mapOf(
            DownloadFilter.ALL to state.allCount,
            DownloadFilter.ACTIVE to state.activeCount,
            DownloadFilter.PAUSED to state.pausedCount,
            DownloadFilter.COMPLETED to state.completedCount
        )
        DownloadFilter.entries.forEach { filter ->
            val count = counts[filter] ?: 0
            FilterChip(
                selected = state.selectedFilter == filter,
                onClick = { onSelect(filter) },
                label = { Text("${filter.label} ($count)") }
            )
        }
    }
}

@Composable
private fun DownloadTaskCard(
    item: DownloadTaskUiItem,
    onClick: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onRetry: () -> Unit,
    onOpen: () -> Unit,
    onDelete: () -> Unit
) {
    val task = item.task
    val statusColor = when (task.status) {
        DownloadStatus.COMPLETED -> EmeraldCompleted
        DownloadStatus.PAUSED -> AmberPaused
        DownloadStatus.FAILED, DownloadStatus.CANCELED -> CoralFailed
        else -> MaterialTheme.colorScheme.primary
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(16.dp),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = task.fileName,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = statusLabel(task.status),
                            style = MaterialTheme.typography.labelSmall,
                            color = statusColor,
                            fontWeight = FontWeight.Medium
                        )
                        if (task.status == DownloadStatus.DOWNLOADING && item.activeThreads > 0) {
                            Text(
                                text = "${item.activeThreads} 线程",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (task.totalBytes > 0L) {
                            Text(
                                text = "${(item.progress * 100f).toInt()}%",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                when (task.status) {
                    DownloadStatus.DOWNLOADING, DownloadStatus.PROBING, DownloadStatus.QUEUED -> {
                        IconButton(onClick = onPause) {
                            Icon(Icons.Default.Pause, contentDescription = "暂停")
                        }
                    }

                    DownloadStatus.PAUSED -> {
                        IconButton(onClick = onResume) {
                            Icon(Icons.Default.PlayArrow, contentDescription = "继续")
                        }
                    }

                    DownloadStatus.FAILED, DownloadStatus.CANCELED -> {
                        IconButton(onClick = onRetry) {
                            Icon(Icons.Default.Refresh, contentDescription = "重试")
                        }
                    }

                    DownloadStatus.COMPLETED -> {
                        IconButton(onClick = onOpen) {
                            Icon(Icons.Default.FolderOpen, contentDescription = "打开文件")
                        }
                    }
                }

                IconButton(onClick = onDelete) {
                    Icon(
                        Icons.Default.DeleteOutline,
                        contentDescription = "删除",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            ChunkProgressBar(
                chunks = item.chunks,
                totalBytes = task.totalBytes,
                overallProgress = item.progress,
                status = task.status
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (task.totalBytes > 0L) {
                        "${Formatters.formatBytes(item.downloadedBytes)} / ${Formatters.formatBytes(task.totalBytes)}"
                    } else {
                        Formatters.formatBytes(item.downloadedBytes)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                if (task.status == DownloadStatus.DOWNLOADING) {
                    Text(
                        text = "${Formatters.formatSpeed(item.speedBytesPerSec)}  •  剩余 ${Formatters.formatEta(item.etaSeconds)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Medium
                    )
                } else if (task.status == DownloadStatus.FAILED && !task.errorMessage.isNullOrBlank()) {
                    Text(
                        text = task.errorMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = CoralFailed,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
private fun EmptyState(filter: DownloadFilter) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(32.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector = Icons.Default.Download,
                contentDescription = null,
                modifier = Modifier.size(56.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
            )
            Text(
                text = when (filter) {
                    DownloadFilter.ALL -> "暂无下载任务"
                    DownloadFilter.ACTIVE -> "当前没有正在下载的任务"
                    DownloadFilter.PAUSED -> "没有暂停或失败的任务"
                    DownloadFilter.COMPLETED -> "还没有已完成的下载"
                },
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = "点击右下角“新建下载”粘贴链接，支持最多 16 线程分片加速与断点续传",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f)
            )
        }
    }
}
