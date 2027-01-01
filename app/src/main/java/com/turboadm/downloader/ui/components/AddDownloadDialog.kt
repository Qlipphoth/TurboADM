package com.turboadm.downloader.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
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
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.unit.dp
import com.turboadm.downloader.data.model.DownloadTask
import kotlin.math.roundToInt

@Composable
fun AddDownloadDialog(
    initialUrl: String = "",
    defaultThreads: Int = DownloadTask.DEFAULT_THREADS,
    onDismiss: () -> Unit,
    onConfirm: (
        url: String,
        preferredFileName: String?,
        threadCount: Int,
        customHeaders: Map<String, String>
    ) -> Unit
) {
    val clipboard = LocalClipboardManager.current
    var url by remember(initialUrl) { mutableStateOf(initialUrl) }
    var fileName by remember { mutableStateOf("") }
    var threads by remember(defaultThreads) { mutableFloatStateOf(defaultThreads.toFloat()) }
    var showAdvanced by remember { mutableStateOf(false) }
    var userAgent by remember { mutableStateOf("") }
    var referer by remember { mutableStateOf("") }
    var cookie by remember { mutableStateOf("") }
    var urlError by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("新建多线程下载") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = url,
                    onValueChange = {
                        url = it
                        urlError = null
                    },
                    label = { Text("下载链接 (HTTP / HTTPS)") },
                    placeholder = { Text("https://example.com/file.zip") },
                    isError = urlError != null,
                    supportingText = urlError?.let { err -> { Text(err) } },
                    singleLine = false,
                    maxLines = 3,
                    trailingIcon = {
                        IconButton(onClick = {
                            val pasted = clipboard.getText()?.text?.trim().orEmpty()
                            if (pasted.isNotEmpty()) {
                                url = pasted
                                urlError = null
                            }
                        }) {
                            Icon(Icons.Default.ContentPaste, contentDescription = "粘贴链接")
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = fileName,
                    onValueChange = { fileName = it },
                    label = { Text("文件名（可选，留空自动识别）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "并发分片线程数",
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Text(
                            text = "${threads.roundToInt()} 线程",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    Slider(
                        value = threads,
                        onValueChange = { threads = it },
                        valueRange = DownloadTask.MIN_THREADS.toFloat()..DownloadTask.MAX_THREADS.toFloat(),
                        steps = DownloadTask.MAX_THREADS - DownloadTask.MIN_THREADS - 1
                    )
                }

                TextButton(
                    onClick = { showAdvanced = !showAdvanced }
                ) {
                    Text("自定义请求头（可选）")
                    Icon(
                        imageVector = if (showAdvanced) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                        contentDescription = null
                    )
                }

                AnimatedVisibility(visible = showAdvanced) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = userAgent,
                            onValueChange = { userAgent = it },
                            label = { Text("User-Agent") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = referer,
                            onValueChange = { referer = it },
                            label = { Text("Referer") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = cookie,
                            onValueChange = { cookie = it },
                            label = { Text("Cookie") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val trimmed = url.trim()
                if (!trimmed.startsWith("http://", ignoreCase = true) &&
                    !trimmed.startsWith("https://", ignoreCase = true)
                ) {
                    urlError = "请输入有效的 http:// 或 https:// 链接"
                    return@TextButton
                }
                val headers = buildMap {
                    if (userAgent.isNotBlank()) put("User-Agent", userAgent.trim())
                    if (referer.isNotBlank()) put("Referer", referer.trim())
                    if (cookie.isNotBlank()) put("Cookie", cookie.trim())
                }
                onConfirm(
                    trimmed,
                    fileName.trim().ifBlank { null },
                    threads.roundToInt(),
                    headers
                )
            }) {
                Text("开始下载")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消")
            }
        }
    )
}
