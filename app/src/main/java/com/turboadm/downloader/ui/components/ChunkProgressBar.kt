package com.turboadm.downloader.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.turboadm.downloader.data.model.DownloadChunk
import com.turboadm.downloader.data.model.DownloadStatus
import com.turboadm.downloader.ui.theme.AmberPaused
import com.turboadm.downloader.ui.theme.CoralFailed
import com.turboadm.downloader.ui.theme.EmeraldCompleted

/**
 * ADM-style multi-segment progress bar that visualizes each thread chunk's real-time fill.
 */
@Composable
fun ChunkProgressBar(
    chunks: List<DownloadChunk>,
    totalBytes: Long,
    overallProgress: Float,
    status: DownloadStatus,
    modifier: Modifier = Modifier
) {
    val activeColor = when (status) {
        DownloadStatus.COMPLETED -> EmeraldCompleted
        DownloadStatus.PAUSED -> AmberPaused
        DownloadStatus.FAILED, DownloadStatus.CANCELED -> CoralFailed
        else -> MaterialTheme.colorScheme.primary
    }
    val trackColor = MaterialTheme.colorScheme.surfaceVariant

    if (status == DownloadStatus.PROBING || (status == DownloadStatus.DOWNLOADING && totalBytes <= 0L)) {
        LinearProgressIndicator(
            modifier = modifier
                .fillMaxWidth()
                .height(8.dp)
                .clip(RoundedCornerShape(4.dp)),
            color = activeColor,
            trackColor = trackColor
        )
        return
    }

    if (chunks.size <= 1 || totalBytes <= 0L) {
        LinearProgressIndicator(
            progress = { overallProgress.coerceIn(0f, 1f) },
            modifier = modifier
                .fillMaxWidth()
                .height(8.dp)
                .clip(RoundedCornerShape(4.dp)),
            color = activeColor,
            trackColor = trackColor
        )
        return
    }

    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(8.dp)
            .clip(RoundedCornerShape(4.dp))
    ) {
        val gapPx = 2.dp.toPx()
        val count = chunks.size
        val totalGap = gapPx * (count - 1)
        val usableWidth = (size.width - totalGap).coerceAtLeast(1f)
        val radius = CornerRadius(2.dp.toPx(), 2.dp.toPx())

        var xCursor = 0f
        chunks.forEach { chunk ->
            val chunkWeight = if (chunk.totalBytes > 0L) {
                chunk.totalBytes.toFloat() / totalBytes.toFloat()
            } else {
                1f / count
            }
            val segWidth = (usableWidth * chunkWeight).coerceAtLeast(2f)

            // Track for this chunk
            drawRoundRect(
                color = trackColor,
                topLeft = Offset(xCursor, 0f),
                size = Size(segWidth, size.height),
                cornerRadius = radius
            )

            // Downloaded fill for this chunk
            val fillWidth = (segWidth * chunk.progress).coerceIn(0f, segWidth)
            if (fillWidth > 0f) {
                drawRoundRect(
                    color = if (chunk.isComplete && status == DownloadStatus.DOWNLOADING) {
                        EmeraldCompleted
                    } else {
                        activeColor
                    },
                    topLeft = Offset(xCursor, 0f),
                    size = Size(fillWidth, size.height),
                    cornerRadius = radius
                )
            }
            xCursor += segWidth + gapPx
        }
    }
}
