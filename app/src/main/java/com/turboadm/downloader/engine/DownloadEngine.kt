package com.turboadm.downloader.engine

import com.turboadm.downloader.data.model.ChunkStatus
import com.turboadm.downloader.data.model.DownloadChunk
import com.turboadm.downloader.data.model.DownloadStatus
import com.turboadm.downloader.data.model.DownloadTask
import com.turboadm.downloader.data.model.TaskRuntimeMetrics
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.coroutineContext
import kotlin.math.min

sealed interface DownloadEvent {
    data class TaskCompleted(val taskId: Long, val fileName: String, val savePath: String) : DownloadEvent
    data class TaskFailed(val taskId: Long, val fileName: String, val reason: String) : DownloadEvent
    data class ActiveCountChanged(val activeCount: Int) : DownloadEvent
}

class DownloadEngine(
    private val store: DownloadStore,
    private val okHttpClient: OkHttpClient,
    private val prober: HttpProber = HttpProber(okHttpClient),
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val minChunkBytes: Long = ChunkPlanner.DEFAULT_MIN_CHUNK_BYTES,
    private val baseRetryDelayMs: Long = 1_000L,
    private val progressFlushIntervalMs: Long = 250L,
    private val canDownloadNow: () -> Boolean = { true }
) {
    private val engineScope = CoroutineScope(SupervisorJob() + ioDispatcher)

    private val schedulerMutex = Mutex()
    private val runningJobs = ConcurrentHashMap<Long, Job>()
    private val pendingQueue = ArrayDeque<Long>()
    private val userPausedTasks = ConcurrentHashMap.newKeySet<Long>()
    private val userCanceledTasks = ConcurrentHashMap.newKeySet<Long>()

    @Volatile
    private var maxConcurrentTasks: Int = 3

    private val _metricsFlow = MutableStateFlow<Map<Long, TaskRuntimeMetrics>>(emptyMap())
    val metricsFlow: StateFlow<Map<Long, TaskRuntimeMetrics>> = _metricsFlow.asStateFlow()

    private val _activeCountFlow = MutableStateFlow(0)
    val activeCountFlow: StateFlow<Int> = _activeCountFlow.asStateFlow()

    private val _events = MutableSharedFlow<DownloadEvent>(extraBufferCapacity = 32)
    val events: SharedFlow<DownloadEvent> = _events.asSharedFlow()

    fun setMaxConcurrentTasks(limit: Int) {
        maxConcurrentTasks = limit.coerceIn(1, 8)
        engineScope.launch { pumpQueue() }
    }

    /**
     * Reconciles any tasks left in active states after an unexpected process kill.
     */
    suspend fun recoverInterruptedTasks() {
        val stale = store.getTasksByStatuses(
            listOf(DownloadStatus.DOWNLOADING, DownloadStatus.PROBING, DownloadStatus.QUEUED)
        )
        for (task in stale) {
            if (!runningJobs.containsKey(task.id)) {
                store.updateTaskStatus(task.id, DownloadStatus.PAUSED, null)
            }
        }
    }

    suspend fun enqueue(
        url: String,
        saveDir: File,
        preferredFileName: String? = null,
        threadCount: Int = DownloadTask.DEFAULT_THREADS,
        maxRetries: Int = DownloadTask.DEFAULT_MAX_RETRIES,
        customHeaders: Map<String, String> = emptyMap(),
        autoStart: Boolean = true
    ): Long {
        val trimmedUrl = url.trim()
        require(trimmedUrl.startsWith("http://", ignoreCase = true) ||
            trimmedUrl.startsWith("https://", ignoreCase = true)) {
            "仅支持 http:// 或 https:// 链接"
        }

        if (!saveDir.exists()) {
            saveDir.mkdirs()
        }

        val initialName = if (!preferredFileName.isNullOrBlank()) {
            HttpProber.sanitizeFileName(preferredFileName)
        } else {
            HttpProber.resolveFileName(trimmedUrl)
        }

        val initialSavePath = allocateUniqueFile(saveDir, initialName).absolutePath
        val now = System.currentTimeMillis()
        val task = DownloadTask(
            url = trimmedUrl,
            resolvedUrl = trimmedUrl,
            fileName = File(initialSavePath).name,
            savePath = initialSavePath,
            threadCount = threadCount.coerceIn(DownloadTask.MIN_THREADS, DownloadTask.MAX_THREADS),
            status = if (autoStart) DownloadStatus.QUEUED else DownloadStatus.PAUSED,
            maxRetries = maxRetries.coerceIn(0, 10),
            customHeaders = customHeaders,
            createdAt = now,
            updatedAt = now
        )
        val taskId = store.insertTask(task)
        if (autoStart) {
            start(taskId)
        }
        return taskId
    }

    suspend fun start(taskId: Long) {
        val task = store.getTask(taskId) ?: return
        if (task.status == DownloadStatus.COMPLETED) return

        userPausedTasks.remove(taskId)
        userCanceledTasks.remove(taskId)

        schedulerMutex.withLock {
            if (runningJobs.containsKey(taskId)) return
            if (!pendingQueue.contains(taskId)) {
                pendingQueue.addLast(taskId)
            }
            store.updateTaskStatus(taskId, DownloadStatus.QUEUED, null)
        }
        pumpQueue()
    }

    suspend fun resume(taskId: Long) = start(taskId)

    suspend fun retry(taskId: Long) = start(taskId)

    suspend fun pause(taskId: Long) {
        userPausedTasks.add(taskId)
        var jobToCancel: Job?
        schedulerMutex.withLock {
            pendingQueue.remove(taskId)
            jobToCancel = runningJobs[taskId]
        }
        jobToCancel?.cancel()
        jobToCancel?.join()

        val task = store.getTask(taskId)
        if (task != null && !task.status.isTerminal) {
            store.updateTaskStatus(taskId, DownloadStatus.PAUSED, null)
        }
        clearMetrics(taskId)
        updateActiveCount()
        pumpQueue()
    }

    suspend fun pauseAll() {
        val activeTasks = store.getTasksByStatuses(
            listOf(DownloadStatus.QUEUED, DownloadStatus.PROBING, DownloadStatus.DOWNLOADING)
        )
        val ids = (activeTasks.map { it.id } + runningJobs.keys + pendingQueue).distinct()
        ids.forEach { userPausedTasks.add(it) }

        val jobs = mutableListOf<Job>()
        schedulerMutex.withLock {
            pendingQueue.clear()
            jobs.addAll(runningJobs.values)
        }
        jobs.forEach { it.cancel() }
        jobs.forEach { it.join() }

        ids.forEach { id ->
            val current = store.getTask(id)
            if (current != null && !current.status.isTerminal) {
                store.updateTaskStatus(id, DownloadStatus.PAUSED, null)
            }
            clearMetrics(id)
        }
        updateActiveCount()
    }

    suspend fun resumeAll() {
        val resumable = store.getTasksByStatuses(
            listOf(DownloadStatus.PAUSED, DownloadStatus.FAILED)
        )
        for (task in resumable) {
            start(task.id)
        }
    }

    suspend fun cancel(taskId: Long) {
        userCanceledTasks.add(taskId)
        var jobToCancel: Job?
        schedulerMutex.withLock {
            pendingQueue.remove(taskId)
            jobToCancel = runningJobs[taskId]
        }
        jobToCancel?.cancel()
        jobToCancel?.join()

        val task = store.getTask(taskId)
        if (task != null) {
            partFileFor(task.savePath).delete()
            store.replaceChunks(taskId, emptyList())
            store.updateTaskDownloadedBytes(taskId, 0L)
            store.updateTaskStatus(taskId, DownloadStatus.CANCELED, null)
        }
        clearMetrics(taskId)
        updateActiveCount()
        pumpQueue()
    }

    suspend fun delete(taskId: Long, deleteFile: Boolean) {
        userCanceledTasks.add(taskId)
        var jobToCancel: Job?
        schedulerMutex.withLock {
            pendingQueue.remove(taskId)
            jobToCancel = runningJobs[taskId]
        }
        jobToCancel?.cancel()
        jobToCancel?.join()

        val task = store.getTask(taskId)
        if (task != null) {
            partFileFor(task.savePath).delete()
            if (deleteFile) {
                File(task.savePath).delete()
            }
        }
        store.deleteTask(taskId)
        clearMetrics(taskId)
        updateActiveCount()
        pumpQueue()
    }

    fun shutdown() {
        engineScope.cancel()
    }

    private suspend fun pumpQueue() {
        schedulerMutex.withLock {
            while (runningJobs.size < maxConcurrentTasks && pendingQueue.isNotEmpty()) {
                val nextTaskId = pendingQueue.removeFirst()
                if (runningJobs.containsKey(nextTaskId)) continue
                if (userPausedTasks.contains(nextTaskId) || userCanceledTasks.contains(nextTaskId)) {
                    continue
                }
                val job = engineScope.launch {
                    try {
                        executeTask(nextTaskId)
                    } finally {
                        withContext(NonCancellable) {
                            runningJobs.remove(nextTaskId)
                            clearMetrics(nextTaskId)
                            updateActiveCount()
                            pumpQueue()
                        }
                    }
                }
                runningJobs[nextTaskId] = job
            }
        }
        updateActiveCount()
    }

    private fun updateActiveCount() {
        val count = runningJobs.size + pendingQueue.size
        if (_activeCountFlow.value != count) {
            _activeCountFlow.value = count
            _events.tryEmit(DownloadEvent.ActiveCountChanged(count))
        }
    }

    private suspend fun executeTask(taskId: Long) {
        if (!canDownloadNow()) {
            store.updateTaskStatus(taskId, DownloadStatus.PAUSED, "当前仅允许在 Wi-Fi 网络下下载")
            return
        }

        val initialBundle = store.getTaskBundle(taskId) ?: return
        var task = initialBundle.task
        var chunks = initialBundle.chunks

        val partFile = partFileFor(task.savePath)
        val hasValidResumeState = chunks.isNotEmpty() && partFile.exists()

        // Step 1: Probe server if starting fresh or .part file was lost
        if (!hasValidResumeState) {
            store.updateTaskStatus(taskId, DownloadStatus.PROBING, null)
            val probe = try {
                executeWithRetry(task.maxRetries) {
                    prober.probe(task.url, task.customHeaders)
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                markFailed(task, "探测文件信息失败: ${e.message ?: e.javaClass.simpleName}")
                return
            }

            // Use server-suggested filename if current name was just an auto-generated placeholder
            val currentFile = File(task.savePath)
            val saveDir = currentFile.parentFile ?: File(".")
            val resolvedFileName = if (shouldAdoptProbedName(task, probe.suggestedFileName)) {
                allocateUniqueFile(saveDir, probe.suggestedFileName).name
            } else {
                task.fileName
            }
            val resolvedSavePath = File(saveDir, resolvedFileName).absolutePath

            val plannedChunks = ChunkPlanner.planChunks(
                taskId = taskId,
                totalBytes = probe.contentLength,
                supportsRange = probe.supportsRange,
                requestedThreads = task.threadCount,
                minChunkBytes = minChunkBytes
            )

            task = task.copy(
                resolvedUrl = probe.resolvedUrl,
                fileName = resolvedFileName,
                savePath = resolvedSavePath,
                mimeType = probe.mimeType,
                totalBytes = probe.contentLength,
                downloadedBytes = 0L,
                supportsRange = probe.supportsRange,
                etag = probe.etag,
                lastModified = probe.lastModified,
                status = DownloadStatus.DOWNLOADING,
                errorMessage = null,
                updatedAt = System.currentTimeMillis()
            )
            store.updateTask(task)
            store.replaceChunks(taskId, plannedChunks)
            chunks = plannedChunks

            // Prepare .part file
            try {
                preparePartFile(partFileFor(task.savePath), task.totalBytes)
            } catch (e: Exception) {
                markFailed(task, "创建本地文件失败: ${e.message ?: e.javaClass.simpleName}")
                return
            }
        } else {
            task = task.copy(
                status = DownloadStatus.DOWNLOADING,
                errorMessage = null,
                updatedAt = System.currentTimeMillis()
            )
            store.updateTask(task)
        }

        // Step 2: Execute multi-threaded chunk download (with single-stream fallback if server ignores Range)
        var attemptFallbackUsed = false
        while (true) {
            try {
                runChunkWorkers(task, chunks)
                break
            } catch (ce: CancellationException) {
                withContext(NonCancellable) {
                    if (!userCanceledTasks.contains(taskId)) {
                        store.updateTaskStatus(taskId, DownloadStatus.PAUSED, null)
                    }
                }
                throw ce
            } catch (e: RangeNotHonoredException) {
                if (attemptFallbackUsed) {
                    markFailed(task, "服务端不支持分片续传且单线程回退失败: ${e.message}")
                    return
                }
                attemptFallbackUsed = true
                // Fallback safely to single-stream download from offset 0
                val fallbackChunk = ChunkPlanner.planChunks(
                    taskId = taskId,
                    totalBytes = task.totalBytes,
                    supportsRange = false,
                    requestedThreads = 1,
                    minChunkBytes = minChunkBytes
                )
                preparePartFile(partFileFor(task.savePath), -1L)
                task = task.copy(
                    supportsRange = false,
                    downloadedBytes = 0L,
                    updatedAt = System.currentTimeMillis()
                )
                store.updateTask(task)
                store.replaceChunks(taskId, fallbackChunk)
                chunks = fallbackChunk
            } catch (e: Exception) {
                markFailed(task, e.message ?: "下载失败")
                return
            }
        }

        // Step 3: Finalize .part -> final file
        try {
            val activePartFile = partFileFor(task.savePath)
            val finalBytes = activePartFile.length()
            if (task.totalBytes > 0L && finalBytes != task.totalBytes) {
                throw IOException("文件大小校验失败: 预期 ${task.totalBytes} 字节，实际 $finalBytes 字节")
            }

            val finalFile = finalizePartFile(activePartFile, File(task.savePath))
            val completedTask = task.copy(
                fileName = finalFile.name,
                savePath = finalFile.absolutePath,
                totalBytes = if (task.totalBytes > 0L) task.totalBytes else finalBytes,
                downloadedBytes = finalBytes,
                status = DownloadStatus.COMPLETED,
                errorMessage = null,
                updatedAt = System.currentTimeMillis()
            )
            store.updateTask(completedTask)
            _events.tryEmit(
                DownloadEvent.TaskCompleted(
                    taskId = task.id,
                    fileName = completedTask.fileName,
                    savePath = completedTask.savePath
                )
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            markFailed(task, "完成文件写入失败: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    private suspend fun runChunkWorkers(
        task: DownloadTask,
        chunks: List<DownloadChunk>
    ) {
        val partFile = partFileFor(task.savePath)
        val speedTracker = SpeedTracker()
        val chunkProgressMap = ConcurrentHashMap<Int, AtomicLong>()
        val activeThreads = AtomicInteger(0)

        chunks.forEach { chunk ->
            chunkProgressMap[chunk.chunkIndex] = AtomicLong(chunk.downloadedBytes)
        }

        fun sumDownloaded(): Long = chunkProgressMap.values.sumOf { it.get() }

        coroutineScope {
            // Periodic metrics & aggregate DB progress publisher
            val reporterJob = launch {
                while (isActive) {
                    val downloaded = sumDownloaded()
                    val remaining = if (task.totalBytes > 0L) {
                        (task.totalBytes - downloaded).coerceAtLeast(0L)
                    } else {
                        -1L
                    }
                    val speed = speedTracker.speedBytesPerSec()
                    val eta = if (remaining >= 0L) speedTracker.estimateEtaSeconds(remaining) else null
                    val snapshot = chunkProgressMap.mapValues { it.value.get() }

                    _metricsFlow.update { current ->
                        current + (task.id to TaskRuntimeMetrics(
                            taskId = task.id,
                            speedBytesPerSec = speed,
                            etaSeconds = eta,
                            activeThreads = activeThreads.get(),
                            liveDownloadedBytes = downloaded,
                            liveChunkDownloaded = snapshot
                        ))
                    }
                    store.updateTaskDownloadedBytes(task.id, downloaded)
                    delay(progressFlushIntervalMs)
                }
            }

            try {
                val pendingChunks = chunks.filter { !it.isComplete }
                pendingChunks.map { chunk ->
                    async(ioDispatcher) {
                        activeThreads.incrementAndGet()
                        try {
                            downloadSingleChunkWithRetry(
                                task = task,
                                chunk = chunk,
                                partFile = partFile,
                                progressCounter = chunkProgressMap.getValue(chunk.chunkIndex),
                                speedTracker = speedTracker
                            )
                        } finally {
                            activeThreads.decrementAndGet()
                        }
                    }
                }.awaitAll()
            } finally {
                reporterJob.cancel()
                withContext(NonCancellable) {
                    store.updateTaskDownloadedBytes(task.id, sumDownloaded())
                }
            }
        }
    }

    private suspend fun downloadSingleChunkWithRetry(
        task: DownloadTask,
        chunk: DownloadChunk,
        partFile: File,
        progressCounter: AtomicLong,
        speedTracker: SpeedTracker
    ) {
        var attempt = 0
        while (true) {
            coroutineContext.ensureActive()
            if (!canDownloadNow()) {
                throw IOException("当前非 Wi-Fi 网络，已暂停下载")
            }

            try {
                downloadChunkAttempt(
                    task = task,
                    chunk = chunk,
                    partFile = partFile,
                    progressCounter = progressCounter,
                    speedTracker = speedTracker
                )
                return
            } catch (ce: CancellationException) {
                withContext(NonCancellable) {
                    store.updateChunkProgress(
                        taskId = task.id,
                        chunkIndex = chunk.chunkIndex,
                        downloadedBytes = progressCounter.get(),
                        status = ChunkStatus.PENDING
                    )
                }
                throw ce
            } catch (rnhe: RangeNotHonoredException) {
                throw rnhe
            } catch (e: NonRetryableHttpException) {
                withContext(NonCancellable) {
                    store.updateChunkProgress(
                        taskId = task.id,
                        chunkIndex = chunk.chunkIndex,
                        downloadedBytes = progressCounter.get(),
                        status = ChunkStatus.FAILED
                    )
                }
                throw e
            } catch (e: Exception) {
                attempt++
                if (attempt > task.maxRetries) {
                    withContext(NonCancellable) {
                        store.updateChunkProgress(
                            taskId = task.id,
                            chunkIndex = chunk.chunkIndex,
                            downloadedBytes = progressCounter.get(),
                            status = ChunkStatus.FAILED
                        )
                    }
                    throw IOException(
                        "分片 #${chunk.chunkIndex + 1} 重试 ${task.maxRetries} 次后仍失败: ${e.message}",
                        e
                    )
                }
                val backoffMs = min(15_000L, baseRetryDelayMs * (1L shl (attempt - 1)))
                delay(backoffMs)
            }
        }
    }

    private suspend fun downloadChunkAttempt(
        task: DownloadTask,
        chunk: DownloadChunk,
        partFile: File,
        progressCounter: AtomicLong,
        speedTracker: SpeedTracker
    ) {
        val currentDownloaded = progressCounter.get()
        if (chunk.totalBytes > 0L && currentDownloaded >= chunk.totalBytes) {
            store.updateChunkProgress(task.id, chunk.chunkIndex, chunk.totalBytes, ChunkStatus.COMPLETED)
            return
        }

        val startOffset = chunk.startByte + currentDownloaded
        val useRangeHeader = task.supportsRange && chunk.endByte >= startOffset

        val reqBuilder = Request.Builder()
            .url(task.resolvedUrl)
            .header("Accept-Encoding", "identity")
            .get()

        var hasUserAgent = false
        task.customHeaders.forEach { (k, v) ->
            if (k.equals("User-Agent", ignoreCase = true)) hasUserAgent = true
            if (!k.equals("Range", ignoreCase = true) &&
                !k.equals("If-Range", ignoreCase = true) &&
                !k.equals("Accept-Encoding", ignoreCase = true)
            ) {
                reqBuilder.header(k, v)
            }
        }
        if (!hasUserAgent) {
            reqBuilder.header("User-Agent", HttpProber.DEFAULT_USER_AGENT)
        }

        if (useRangeHeader) {
            reqBuilder.header("Range", "bytes=$startOffset-${chunk.endByte}")
            val validator = task.etag ?: task.lastModified
            if (!validator.isNullOrBlank()) {
                reqBuilder.header("If-Range", validator)
            }
        }

        store.updateChunkProgress(task.id, chunk.chunkIndex, currentDownloaded, ChunkStatus.DOWNLOADING)

        val call: Call = okHttpClient.newCall(reqBuilder.build())
        val cancelHook = coroutineContext[Job]?.invokeOnCompletion { cause ->
            if (cause != null) {
                call.cancel()
            }
        }

        try {
            call.execute().use { response ->
                val code = response.code
                if (useRangeHeader && code == 200) {
                    // Server ignored Range or remote file changed (If-Range mismatch)
                    throw RangeNotHonoredException("服务端返回 200 而非 206，切换单线程重新下载")
                }
                if (code == 416) {
                    throw RangeNotHonoredException("服务端返回 416 Range Not Satisfiable")
                }
                if (!response.isSuccessful && code != 206) {
                    if (isRetryableHttpCode(code)) {
                        throw IOException("HTTP $code ${response.message}")
                    } else {
                        throw NonRetryableHttpException("HTTP $code ${response.message}")
                    }
                }

                val body = response.body ?: throw IOException("响应体为空")
                val inputStream = body.byteStream()
                val buffer = ByteArray(BUFFER_SIZE)

                var chunkDownloaded = currentDownloaded
                var lastPersistMs = System.currentTimeMillis()
                var bytesSincePersist = 0L

                RandomAccessFile(partFile, "rw").use { raf ->
                    raf.seek(chunk.startByte + chunkDownloaded)

                    while (true) {
                        coroutineContext.ensureActive()
                        val read = inputStream.read(buffer)
                        if (read == -1) break

                        val bytesToWrite = if (chunk.totalBytes > 0L) {
                            val remainingInChunk = chunk.totalBytes - chunkDownloaded
                            if (remainingInChunk <= 0L) break
                            min(read.toLong(), remainingInChunk).toInt()
                        } else {
                            read
                        }

                        raf.write(buffer, 0, bytesToWrite)
                        chunkDownloaded += bytesToWrite
                        progressCounter.set(chunkDownloaded)
                        speedTracker.record(bytesToWrite.toLong())
                        bytesSincePersist += bytesToWrite

                        val now = System.currentTimeMillis()
                        if (now - lastPersistMs >= progressFlushIntervalMs ||
                            bytesSincePersist >= PERSIST_BYTE_THRESHOLD
                        ) {
                            store.updateChunkProgress(
                                taskId = task.id,
                                chunkIndex = chunk.chunkIndex,
                                downloadedBytes = chunkDownloaded,
                                status = ChunkStatus.DOWNLOADING
                            )
                            lastPersistMs = now
                            bytesSincePersist = 0L
                        }

                        if (chunk.totalBytes > 0L && chunkDownloaded >= chunk.totalBytes) {
                            break
                        }
                    }
                }

                if (chunk.totalBytes > 0L && chunkDownloaded < chunk.totalBytes) {
                    throw IOException(
                        "分片提前断开: 已下载 $chunkDownloaded / ${chunk.totalBytes} 字节"
                    )
                }

                store.updateChunkProgress(
                    taskId = task.id,
                    chunkIndex = chunk.chunkIndex,
                    downloadedBytes = chunkDownloaded,
                    status = ChunkStatus.COMPLETED
                )
            }
        } finally {
            cancelHook?.dispose()
        }
    }

    private suspend fun <T> executeWithRetry(maxRetries: Int, block: () -> T): T {
        var attempt = 0
        while (true) {
            coroutineContext.ensureActive()
            try {
                return block()
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                attempt++
                if (attempt > maxRetries) throw e
                val delayMs = min(10_000L, baseRetryDelayMs * (1L shl (attempt - 1)))
                delay(delayMs)
            }
        }
    }

    private fun preparePartFile(partFile: File, totalBytes: Long) {
        partFile.parentFile?.mkdirs()
        RandomAccessFile(partFile, "rw").use { raf ->
            if (totalBytes > 0L) {
                raf.setLength(totalBytes)
            } else {
                raf.setLength(0L)
            }
        }
    }

    private fun finalizePartFile(partFile: File, targetFile: File): File {
        val destination = if (!targetFile.exists()) {
            targetFile
        } else {
            allocateUniqueFile(targetFile.parentFile ?: File("."), targetFile.name)
        }
        if (partFile.renameTo(destination)) {
            return destination
        }
        // Fallback across mount boundaries
        partFile.copyTo(destination, overwrite = true)
        partFile.delete()
        return destination
    }

    private suspend fun markFailed(task: DownloadTask, message: String) {
        withContext(NonCancellable) {
            store.updateTaskStatus(task.id, DownloadStatus.FAILED, message)
            _events.tryEmit(DownloadEvent.TaskFailed(task.id, task.fileName, message))
        }
    }

    private fun clearMetrics(taskId: Long) {
        _metricsFlow.update { it - taskId }
    }

    private fun shouldAdoptProbedName(task: DownloadTask, suggestedName: String): Boolean {
        if (suggestedName.isBlank()) return false
        val urlDerived = HttpProber.resolveFileName(task.url)
        return task.fileName.startsWith("download_") ||
            task.fileName == urlDerived && suggestedName != urlDerived
    }

    private fun isRetryableHttpCode(code: Int): Boolean =
        code == 408 || code == 429 || code in 500..599

    private class RangeNotHonoredException(message: String) : IOException(message)
    private class NonRetryableHttpException(message: String) : IOException(message)

    companion object {
        private const val BUFFER_SIZE = 32 * 1024
        private const val PERSIST_BYTE_THRESHOLD = 256L * 1024L

        fun partFileFor(savePath: String): File = File("$savePath.part")

        fun allocateUniqueFile(directory: File, fileName: String): File {
            val clean = HttpProber.sanitizeFileName(fileName)
            val candidate = File(directory, clean)
            if (!candidate.exists() && !partFileFor(candidate.absolutePath).exists()) {
                return candidate
            }
            val dotIndex = clean.lastIndexOf('.')
            val baseName = if (dotIndex > 0) clean.substring(0, dotIndex) else clean
            val extension = if (dotIndex > 0) clean.substring(dotIndex) else ""

            var counter = 1
            while (counter < 10_000) {
                val next = File(directory, "$baseName ($counter)$extension")
                if (!next.exists() && !partFileFor(next.absolutePath).exists()) {
                    return next
                }
                counter++
            }
            return File(directory, "${baseName}_${System.currentTimeMillis()}$extension")
        }
    }
}
