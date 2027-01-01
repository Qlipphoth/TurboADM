package com.turboadm.downloader.engine

import java.util.ArrayDeque

/**
 * Sliding-window download speed & ETA estimator.
 */
class SpeedTracker(
    private val windowMs: Long = 3_000L
) {
    private data class Sample(val timestampMs: Long, val bytes: Long)

    private val lock = Any()
    private val samples = ArrayDeque<Sample>()
    private var totalWindowBytes = 0L

    fun record(bytes: Long, nowMs: Long = System.currentTimeMillis()) {
        if (bytes <= 0L) return
        synchronized(lock) {
            samples.addLast(Sample(nowMs, bytes))
            totalWindowBytes += bytes
            pruneLocked(nowMs)
        }
    }

    fun speedBytesPerSec(nowMs: Long = System.currentTimeMillis()): Long {
        synchronized(lock) {
            pruneLocked(nowMs)
            if (samples.isEmpty() || totalWindowBytes <= 0L) return 0L
            val oldest = samples.peekFirst()?.timestampMs ?: return 0L
            val elapsedMs = (nowMs - oldest).coerceAtLeast(250L)
            return (totalWindowBytes * 1000L) / elapsedMs
        }
    }

    fun estimateEtaSeconds(
        remainingBytes: Long,
        nowMs: Long = System.currentTimeMillis()
    ): Long? {
        if (remainingBytes <= 0L) return 0L
        val speed = speedBytesPerSec(nowMs)
        if (speed <= 0L) return null
        return remainingBytes / speed
    }

    fun reset() {
        synchronized(lock) {
            samples.clear()
            totalWindowBytes = 0L
        }
    }

    private fun pruneLocked(nowMs: Long) {
        val cutoff = nowMs - windowMs
        while (true) {
            val head = samples.peekFirst() ?: break
            if (head.timestampMs >= cutoff) break
            val removed = samples.removeFirst()
            totalWindowBytes = (totalWindowBytes - removed.bytes).coerceAtLeast(0L)
        }
    }
}
