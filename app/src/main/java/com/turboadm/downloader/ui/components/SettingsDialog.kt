package com.turboadm.downloader.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.turboadm.downloader.data.model.DownloadSettings
import com.turboadm.downloader.data.model.DownloadTask
import kotlin.math.roundToInt

@Composable
fun SettingsDialog(
    currentSettings: DownloadSettings,
    onDismiss: () -> Unit,
    onSave: (DownloadSettings) -> Unit
) {
    var defaultThreads by remember(currentSettings) {
        mutableFloatStateOf(currentSettings.defaultThreads.toFloat())
    }
    var maxConcurrent by remember(currentSettings) {
        mutableFloatStateOf(currentSettings.maxConcurrentTasks.toFloat())
    }
    var maxRetries by remember(currentSettings) {
        mutableFloatStateOf(currentSettings.maxRetries.toFloat())
    }
    var wifiOnly by remember(currentSettings) {
        mutableStateOf(currentSettings.wifiOnly)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("下载引擎设置") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                SliderSettingRow(
                    title = "默认单任务线程数",
                    valueText = "${defaultThreads.roundToInt()} 线程",
                    value = defaultThreads,
                    range = DownloadTask.MIN_THREADS.toFloat()..DownloadTask.MAX_THREADS.toFloat(),
                    steps = DownloadTask.MAX_THREADS - DownloadTask.MIN_THREADS - 1,
                    onValueChange = { defaultThreads = it }
                )

                SliderSettingRow(
                    title = "同时下载任务上限",
                    valueText = "${maxConcurrent.roundToInt()} 个",
                    value = maxConcurrent,
                    range = 1f..5f,
                    steps = 3,
                    onValueChange = { maxConcurrent = it }
                )

                SliderSettingRow(
                    title = "分片失败自动重试次数",
                    valueText = "${maxRetries.roundToInt()} 次",
                    value = maxRetries,
                    range = 0f..10f,
                    steps = 9,
                    onValueChange = { maxRetries = it }
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("仅在 Wi-Fi 下下载", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            "开启后移动网络会自动暂停下载",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(checked = wifiOnly, onCheckedChange = { wifiOnly = it })
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                onSave(
                    DownloadSettings(
                        defaultThreads = defaultThreads.roundToInt(),
                        maxConcurrentTasks = maxConcurrent.roundToInt(),
                        maxRetries = maxRetries.roundToInt(),
                        wifiOnly = wifiOnly
                    )
                )
            }) {
                Text("保存")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消")
            }
        }
    )
}

@Composable
private fun SliderSettingRow(
    title: String,
    valueText: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    steps: Int,
    onValueChange: (Float) -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            Text(
                valueText,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary
            )
        }
        Slider(
            value = value,
            onValueChange = onValueChange,
            valueRange = range,
            steps = steps
        )
    }
}
