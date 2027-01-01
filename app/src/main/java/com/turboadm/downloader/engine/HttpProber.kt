package com.turboadm.downloader.engine

import com.turboadm.downloader.data.model.ProbeResult
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.net.URLDecoder
import java.nio.charset.StandardCharsets

class HttpProber(
    private val okHttpClient: OkHttpClient
) {
    /**
     * Probes the target URL to discover final redirect URL, content length, Range support,
     * ETag/Last-Modified validators, MIME type, and suggested filename.
     *
     * Strategy:
     * 1. Send a lightweight `GET` with `Range: bytes=0-0` first or fallback from `HEAD`.
     *    Doing `HEAD` first avoids downloading any payload when servers advertise `Accept-Ranges: bytes`
     *    and `Content-Length`. If `HEAD` fails (e.g., 405/403/501) or omits `Content-Length` /
     *    `Accept-Ranges`, we issue a `GET` with `Range: bytes=0-0` to reliably probe range support.
     */
    fun probe(url: String, customHeaders: Map<String, String> = emptyMap()): ProbeResult {
        val headResult = runCatching { probeWithHead(url, customHeaders) }.getOrNull()
        if (headResult != null && headResult.contentLength > 0L && headResult.supportsRange) {
            return headResult
        }

        val rangeResult = runCatching { probeWithRangeGet(url, customHeaders) }.getOrNull()
        if (rangeResult != null) {
            return rangeResult
        }

        if (headResult != null) {
            return headResult
        }

        // Final fallback: direct probe using HEAD or GET without Range to surface the real HTTP error
        return probeWithRangeGet(url, customHeaders)
    }

    private fun probeWithHead(url: String, customHeaders: Map<String, String>): ProbeResult? {
        val request = buildRequest(url, customHeaders).head().build()
        okHttpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                return null
            }
            val resolvedUrl = response.request.url.toString()
            val contentLength = response.header("Content-Length")?.toLongOrNull() ?: -1L
            val acceptRanges = response.header("Accept-Ranges")
            val supportsRange = acceptRanges?.equals("bytes", ignoreCase = true) == true &&
                contentLength > 0L
            return buildProbeResult(
                response = response,
                resolvedUrl = resolvedUrl,
                contentLength = contentLength,
                supportsRange = supportsRange
            )
        }
    }

    private fun probeWithRangeGet(url: String, customHeaders: Map<String, String>): ProbeResult {
        val request = buildRequest(url, customHeaders)
            .header("Range", "bytes=0-0")
            .get()
            .build()

        okHttpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful && response.code != 206) {
                throw IOException("HTTP ${response.code} ${response.message}")
            }
            val resolvedUrl = response.request.url.toString()
            val contentRange = response.header("Content-Range")
            val parsedTotal = parseContentRangeTotal(contentRange)
            val isPartial = response.code == 206

            val contentLength = when {
                parsedTotal != null && parsedTotal > 0L -> parsedTotal
                !isPartial -> response.header("Content-Length")?.toLongOrNull() ?: -1L
                else -> -1L
            }

            val supportsRange = isPartial && contentLength > 0L
            return buildProbeResult(
                response = response,
                resolvedUrl = resolvedUrl,
                contentLength = contentLength,
                supportsRange = supportsRange
            )
        }
    }

    private fun buildProbeResult(
        response: Response,
        resolvedUrl: String,
        contentLength: Long,
        supportsRange: Boolean
    ): ProbeResult {
        val contentDisposition = response.header("Content-Disposition")
        val mimeType = response.header("Content-Type")?.substringBefore(';')?.trim()
        val fileName = resolveFileName(resolvedUrl, contentDisposition)
        return ProbeResult(
            resolvedUrl = resolvedUrl,
            contentLength = contentLength,
            supportsRange = supportsRange,
            etag = response.header("ETag"),
            lastModified = response.header("Last-Modified"),
            mimeType = mimeType,
            suggestedFileName = fileName
        )
    }

    private fun buildRequest(url: String, customHeaders: Map<String, String>): Request.Builder {
        val builder = Request.Builder()
            .url(url)
            .header("Accept-Encoding", "identity")
        var hasUserAgent = false
        customHeaders.forEach { (k, v) ->
            if (k.equals("User-Agent", ignoreCase = true)) {
                hasUserAgent = true
            }
            if (!k.equals("Range", ignoreCase = true) &&
                !k.equals("Accept-Encoding", ignoreCase = true)
            ) {
                builder.header(k, v)
            }
        }
        if (!hasUserAgent) {
            builder.header("User-Agent", DEFAULT_USER_AGENT)
        }
        return builder
    }

    companion object {
        const val DEFAULT_USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) TurboADM/1.0"

        private val CONTENT_RANGE_REGEX = Regex("""bytes\s+\d+-\d+/(\d+|\*)""", RegexOption.IGNORE_CASE)
        private val RFC5987_FILENAME_REGEX =
            Regex("""filename\*\s*=\s*(?:UTF-8''|utf-8'')([^;\r\n]+)""")
        private val QUOTED_FILENAME_REGEX = Regex("""filename\s*=\s*"([^"]+)"""", RegexOption.IGNORE_CASE)
        private val PLAIN_FILENAME_REGEX = Regex("""filename\s*=\s*([^;\r\n]+)""", RegexOption.IGNORE_CASE)

        fun parseContentRangeTotal(contentRange: String?): Long? {
            if (contentRange.isNullOrBlank()) return null
            val match = CONTENT_RANGE_REGEX.find(contentRange) ?: return null
            val totalStr = match.groupValues[1]
            return if (totalStr == "*") null else totalStr.toLongOrNull()
        }

        fun resolveFileName(url: String, contentDisposition: String? = null): String {
            val fromHeader = parseContentDispositionFileName(contentDisposition)
            if (!fromHeader.isNullOrBlank()) {
                return sanitizeFileName(fromHeader)
            }

            val withoutQuery = url.substringBefore('?').substringBefore('#')
            val lastSegment = withoutQuery.substringAfterLast('/', "")
            val decoded = runCatching {
                URLDecoder.decode(lastSegment, StandardCharsets.UTF_8.name())
            }.getOrDefault(lastSegment)

            return if (decoded.isNotBlank() && decoded != "." && decoded != "..") {
                sanitizeFileName(decoded)
            } else {
                "download_${System.currentTimeMillis()}.bin"
            }
        }

        fun parseContentDispositionFileName(header: String?): String? {
            if (header.isNullOrBlank()) return null
            RFC5987_FILENAME_REGEX.find(header)?.groupValues?.getOrNull(1)?.let { encoded ->
                val decoded = runCatching {
                    URLDecoder.decode(encoded.trim(), StandardCharsets.UTF_8.name())
                }.getOrNull()
                if (!decoded.isNullOrBlank()) return decoded
            }
            QUOTED_FILENAME_REGEX.find(header)?.groupValues?.getOrNull(1)?.let { quoted ->
                if (quoted.isNotBlank()) return quoted.trim()
            }
            PLAIN_FILENAME_REGEX.find(header)?.groupValues?.getOrNull(1)?.let { plain ->
                val cleaned = plain.trim().trim('"')
                if (cleaned.isNotBlank()) return cleaned
            }
            return null
        }

        fun sanitizeFileName(raw: String): String {
            val cleaned = raw
                .replace(Regex("""[\\/:*?"<>|\u0000-\u001F]"""), "_")
                .trim()
                .trimStart('.')
            return if (cleaned.isBlank()) {
                "download_${System.currentTimeMillis()}.bin"
            } else {
                cleaned.take(180)
            }
        }
    }
}
