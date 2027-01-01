package com.turboadm.downloader.engine

import com.turboadm.downloader.data.model.ChunkStatus
import com.turboadm.downloader.data.model.DownloadChunk
import com.turboadm.downloader.data.model.DownloadStatus
import com.turboadm.downloader.data.model.DownloadTask
import com.turboadm.downloader.data.model.DownloadTaskBundle
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.Random
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

class DownloadEngineIntegrationTest {

    private lateinit var server: MockWebServer
    private lateinit var tempDir: File
    private lateinit var store: InMemoryDownloadStore
    private lateinit var engine: DownloadEngine
    private lateinit var okHttpClient: OkHttpClient

    @Before
    fun setUp() {
        server = MockWebServer()
        tempDir = Files.createTempDirectory("turboadm-test").toFile()
        store = InMemoryDownloadStore()
        okHttpClient = OkHttpClient.Builder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(5, TimeUnit.SECONDS)
            .build()
        engine = DownloadEngine(
            store = store,
            okHttpClient = okHttpClient,
            minChunkBytes = 32 * 1024L,
            baseRetryDelayMs = 50L,
            progressFlushIntervalMs = 50L
        )
    }

    @After
    fun tearDown() {
        engine.shutdown()
        server.shutdown()
        tempDir.deleteRecursively()
    }

    @Test
    fun `multi-threaded range download produces byte-identical file`() = runBlocking {
        val payload = ByteArray(512 * 1024).also { Random(42).nextBytes(it) }
        val rangeRequests = AtomicInteger(0)

        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (request.method == "HEAD") {
                    return MockResponse()
                        .setResponseCode(200)
                        .addHeader("Content-Length", payload.size)
                        .addHeader("Accept-Ranges", "bytes")
                        .addHeader("ETag", "\"etag-v1\"")
                        .addHeader("Content-Disposition", "attachment; filename=\"sample.bin\"")
                }
                val range = request.getHeader("Range")
                if (range != null && range.startsWith("bytes=")) {
                    rangeRequests.incrementAndGet()
                    val (start, end) = parseRange(range, payload.size)
                    val slice = payload.copyOfRange(start, end + 1)
                    return MockResponse()
                        .setResponseCode(206)
                        .addHeader("Accept-Ranges", "bytes")
                        .addHeader("Content-Range", "bytes $start-$end/${payload.size}")
                        .addHeader("Content-Length", slice.size)
                        .addHeader("ETag", "\"etag-v1\"")
                        .setBody(Buffer().write(slice))
                }
                return MockResponse().setResponseCode(400)
            }
        }
        server.start()

        val taskId = engine.enqueue(
            url = server.url("/files/download").toString(),
            saveDir = tempDir,
            threadCount = 4
        )

        val completed = waitForStatus(taskId, DownloadStatus.COMPLETED)
        assertEquals("sample.bin", completed.task.fileName)
        assertEquals(4, completed.chunks.size)
        assertTrue("Expected at least 4 Range requests", rangeRequests.get() >= 4)

        val outputFile = File(completed.task.savePath)
        assertTrue(outputFile.exists())
        assertFalse(DownloadEngine.partFileFor(completed.task.savePath).exists())
        assertArrayEquals(payload, outputFile.readBytes())
    }

    @Test
    fun `pause and resume continues from persisted byte offsets without corruption`() = runBlocking {
        val payload = ByteArray(400 * 1024).also { Random(99).nextBytes(it) }
        val nonZeroResumeSeen = AtomicInteger(0)

        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (request.method == "HEAD") {
                    return MockResponse()
                        .setResponseCode(200)
                        .addHeader("Content-Length", payload.size)
                        .addHeader("Accept-Ranges", "bytes")
                        .addHeader("ETag", "\"resume-etag\"")
                }
                val range = request.getHeader("Range") ?: return MockResponse().setResponseCode(400)
                val (start, end) = parseRange(range, payload.size)
                if (start > 0 && start != 100 * 1024 && start != 200 * 1024 && start != 300 * 1024) {
                    nonZeroResumeSeen.incrementAndGet()
                }
                val slice = payload.copyOfRange(start, end + 1)
                return MockResponse()
                    .setResponseCode(206)
                    .addHeader("Content-Range", "bytes $start-$end/${payload.size}")
                    .addHeader("Content-Length", slice.size)
                    .addHeader("ETag", "\"resume-etag\"")
                    .throttleBody(16 * 1024L, 40, TimeUnit.MILLISECONDS)
                    .setBody(Buffer().write(slice))
            }
        }
        server.start()

        val taskId = engine.enqueue(
            url = server.url("/video/test.mp4").toString(),
            saveDir = tempDir,
            threadCount = 4
        )

        // Wait until some bytes have been downloaded, then pause
        withTimeout(5_000L) {
            while (true) {
                val bundle = store.getTaskBundle(taskId)
                if (bundle != null && bundle.task.downloadedBytes >= 32 * 1024L) {
                    break
                }
                delay(40L)
            }
        }

        engine.pause(taskId)
        val pausedBundle = store.getTaskBundle(taskId)!!
        assertEquals(DownloadStatus.PAUSED, pausedBundle.task.status)
        assertTrue(pausedBundle.task.downloadedBytes > 0L)
        assertTrue(pausedBundle.task.downloadedBytes < payload.size.toLong())
        assertTrue(DownloadEngine.partFileFor(pausedBundle.task.savePath).exists())

        // Resume and verify exact byte integrity
        engine.resume(taskId)
        val completed = waitForStatus(taskId, DownloadStatus.COMPLETED)
        val outputFile = File(completed.task.savePath)
        assertArrayEquals(payload, outputFile.readBytes())
        assertTrue("Expected resumed chunks to request mid-chunk offsets", nonZeroResumeSeen.get() > 0)
    }

    @Test
    fun `transient 503 failures are automatically retried`() = runBlocking {
        val payload = ByteArray(128 * 1024).also { Random(7).nextBytes(it) }
        val failuresRemaining = AtomicInteger(2)

        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (request.method == "HEAD") {
                    return MockResponse()
                        .setResponseCode(200)
                        .addHeader("Content-Length", payload.size)
                        .addHeader("Accept-Ranges", "bytes")
                }
                if (failuresRemaining.getAndDecrement() > 0) {
                    return MockResponse().setResponseCode(503).setBody("Temporary Overload")
                }
                val range = request.getHeader("Range") ?: return MockResponse().setResponseCode(400)
                val (start, end) = parseRange(range, payload.size)
                val slice = payload.copyOfRange(start, end + 1)
                return MockResponse()
                    .setResponseCode(206)
                    .addHeader("Content-Range", "bytes $start-$end/${payload.size}")
                    .addHeader("Content-Length", slice.size)
                    .setBody(Buffer().write(slice))
            }
        }
        server.start()

        val taskId = engine.enqueue(
            url = server.url("/retry/archive.bin").toString(),
            saveDir = tempDir,
            threadCount = 2,
            maxRetries = 3
        )

        val completed = waitForStatus(taskId, DownloadStatus.COMPLETED)
        assertArrayEquals(payload, File(completed.task.savePath).readBytes())
    }

    @Test
    fun `single-stream fallback works when server does not support Range`() = runBlocking {
        val payload = ByteArray(96 * 1024).also { Random(123).nextBytes(it) }

        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                return MockResponse()
                    .setResponseCode(200)
                    .addHeader("Content-Length", payload.size)
                    .setBody(Buffer().write(payload))
            }
        }
        server.start()

        val taskId = engine.enqueue(
            url = server.url("/legacy/file.dat").toString(),
            saveDir = tempDir,
            threadCount = 4
        )

        val completed = waitForStatus(taskId, DownloadStatus.COMPLETED)
        assertEquals(1, completed.chunks.size)
        assertFalse(completed.task.supportsRange)
        assertArrayEquals(payload, File(completed.task.savePath).readBytes())
    }

    private suspend fun waitForStatus(taskId: Long, expected: DownloadStatus): DownloadTaskBundle {
        return withTimeout(10_000L) {
            while (true) {
                val bundle = store.getTaskBundle(taskId)
                if (bundle != null && bundle.task.status == expected) {
                    return@withTimeout bundle
                }
                if (bundle != null && bundle.task.status == DownloadStatus.FAILED) {
                    throw AssertionError("Task failed unexpectedly: ${bundle.task.errorMessage}")
                }
                delay(40L)
            }
            @Suppress("UNREACHABLE_CODE")
            error("Unreachable")
        }
    }

    private fun parseRange(rangeHeader: String, totalLength: Int): Pair<Int, Int> {
        val spec = rangeHeader.removePrefix("bytes=").split("-")
        val start = spec[0].toInt()
        val end = if (spec.size > 1 && spec[1].isNotBlank()) {
            spec[1].toInt().coerceAtMost(totalLength - 1)
        } else {
            totalLength - 1
        }
        return start to end
    }

    private class InMemoryDownloadStore : DownloadStore {
        private val idGen = AtomicLong(1L)
        private val tasks = ConcurrentHashMap<Long, DownloadTask>()
        private val chunks = ConcurrentHashMap<Long, MutableMap<Int, DownloadChunk>>()
        private val revision = MutableStateFlow(0L)

        override fun observeAllTasks(): Flow<List<DownloadTaskBundle>> = revision.map {
            tasks.values.sortedByDescending { it.createdAt }.map { task ->
                DownloadTaskBundle(
                    task = task,
                    chunks = chunks[task.id]?.values?.sortedBy { it.chunkIndex }.orEmpty()
                )
            }
        }

        override suspend fun getTaskBundle(taskId: Long): DownloadTaskBundle? {
            val task = tasks[taskId] ?: return null
            val list = chunks[taskId]?.values?.sortedBy { it.chunkIndex }.orEmpty()
            return DownloadTaskBundle(task, list)
        }

        override suspend fun getTask(taskId: Long): DownloadTask? = tasks[taskId]

        override suspend fun getTasksByStatuses(statuses: List<DownloadStatus>): List<DownloadTask> =
            tasks.values.filter { it.status in statuses }

        override suspend fun insertTask(task: DownloadTask): Long {
            val id = idGen.getAndIncrement()
            tasks[id] = task.copy(id = id)
            revision.value++
            return id
        }

        override suspend fun updateTask(task: DownloadTask) {
            tasks[task.id] = task
            revision.value++
        }

        override suspend fun updateTaskStatus(
            taskId: Long,
            status: DownloadStatus,
            errorMessage: String?
        ) {
            tasks.computeIfPresent(taskId) { _, old ->
                old.copy(status = status, errorMessage = errorMessage)
            }
            revision.value++
        }

        override suspend fun updateTaskDownloadedBytes(taskId: Long, downloadedBytes: Long) {
            tasks.computeIfPresent(taskId) { _, old ->
                old.copy(downloadedBytes = downloadedBytes)
            }
            revision.value++
        }

        override suspend fun replaceChunks(taskId: Long, chunks: List<DownloadChunk>) {
            val map = ConcurrentHashMap<Int, DownloadChunk>()
            chunks.forEach { map[it.chunkIndex] = it }
            this.chunks[taskId] = map
            revision.value++
        }

        override suspend fun updateChunkProgress(
            taskId: Long,
            chunkIndex: Int,
            downloadedBytes: Long,
            status: ChunkStatus
        ) {
            chunks[taskId]?.computeIfPresent(chunkIndex) { _, old ->
                old.copy(downloadedBytes = downloadedBytes, status = status)
            }
            revision.value++
        }

        override suspend fun deleteTask(taskId: Long) {
            tasks.remove(taskId)
            chunks.remove(taskId)
            revision.value++
        }
    }
}
