package com.turboadm.downloader.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.turboadm.downloader.data.model.DownloadStatus
import com.turboadm.downloader.ui.DownloadTaskUiItem
import com.turboadm.downloader.ui.Formatters
import com.turboadm.downloader.ui.theme.CoralFailed

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TaskDetailSheet(
    item: DownloadTaskUiItem,
    onDismiss: () -> Unit,
    onOpenFile: (String, String?) -> Unit,
    onDelete: (taskId: Long, deleteFile: Boolean) -> Unit
) {
    val clipboard = LocalClipboardManager.current
    val task = item.task

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 8.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = task.fileName,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )

            DetailRow("状态", statusLabel(task.status))
            DetailRow(
                "大小",
                "${Formatters.formatBytes(item.downloadedBytes)} / ${Formatters.formatBytes(task.totalBytes)}"
            )
            DetailRow("断点续传", if (task.supportsRange) "支持 (Accept-Ranges)" else "单流模式")
            DetailRow("分片线程", "${item.chunks.size.coerceAtLeast(1)} / 配置 ${task.threadCount}")
            DetailRow("保存路径", task.savePath)
            DetailRow("原始链接", task.url)
            if (!task.etag.isNullOrBlank()) {
                DetailRow("ETag", task.etag)
            }
            if (!task.errorMessage.isNullOrBlank()) {
                Text(
                    text = "错误信息：${task.errorMessage}",
                    style = MaterialTheme.typography.bodySmall,
                    color = CoralFailed
                )
            }

            if (item.chunks.isNotEmpty()) {
                HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                Text(
                    text = "分片进度明细 (${item.chunks.size} 线程)",
                    style = MaterialTheme.typography.labelLarge
                )
                item.chunks.forEach { chunk ->
                    val pct = (chunk.progress * 100f).toInt()
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "线程 #${chunk.chunkIndex + 1}",
                                style = MaterialTheme.typography.bodySmall
                            )
                            Text(
                                text = "${Formatters.formatBytes(chunk.downloadedBytes)} / ${Formatters.formatBytes(chunk.totalBytes)} ($pct%)",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        LinearProgressIndicator(
                            progress = { chunk.progress },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }

            HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (task.status == DownloadStatus.COMPLETED) {
                    Button(
                        onClick = {
                            onOpenFile(task.savePath, task.mimeType)
                            onDismiss()
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("打开文件")
                    }
                }
                OutlinedButton(
                    onClick = {
                        clipboard.setText(AnnotatedString(task.url))
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    Text("复制链接")
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = {
                        onDelete(task.id, false)
                        onDismiss()
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    Text("仅移除记录")
                }
                Button(
                    onClick = {
                        onDelete(task.id, true)
                        onDismiss()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = CoralFailed),
                    modifier = Modifier.weight(1f)
                ) {
                    Text("删除含文件")
                }
            }

            Spacer(modifier = Modifier.height(20.dp))
        }
    }
}

@Composable
private fun DetailRow(label: String, value: String) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall
        )
    }
}

fun statusLabel(status: DownloadStatus): String = when (status) {
    DownloadStatus.QUEUED -> "排队中"
    DownloadStatus.PROBING -> "探测资源..."
    DownloadStatus.DOWNLOADING -> "下载中"
    DownloadStatus.PAUSED -> "已暂停"
    DownloadStatus.COMPLETED -> "已完成"
    DownloadStatus.FAILED -> "下载失败"
    DownloadStatus.CANCELED -> "已取消"
}
