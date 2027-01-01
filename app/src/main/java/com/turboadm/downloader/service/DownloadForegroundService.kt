package com.turboadm.downloader.service

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.turboadm.downloader.MainActivity
import com.turboadm.downloader.R
import com.turboadm.downloader.TurboAdmApplication
import com.turboadm.downloader.engine.DownloadEvent
import com.turboadm.downloader.ui.Formatters
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

class DownloadForegroundService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var wakeLock: PowerManager.WakeLock? = null
    private var isStartedInForeground = false

    override fun onCreate() {
        super.onCreate()
        ensureNotificationChannels(this)
        acquireWakeLock()
        observeDownloads()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!isStartedInForeground) {
            promoteToForeground(
                buildProgressNotification(
                    title = "TurboADM 正在准备下载",
                    text = "初始化多线程下载引擎...",
                    progressPercent = -1
                )
            )
            isStartedInForeground = true
        }
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        serviceScope.cancel()
        releaseWakeLock()
        super.onDestroy()
    }

    private fun observeDownloads() {
        val app = application as TurboAdmApplication
        val engine = app.downloadEngine
        val store = app.downloadStore

        // Observe terminal events for user alerts
        serviceScope.launch {
            engine.events.collect { event ->
                when (event) {
                    is DownloadEvent.TaskCompleted -> {
                        postEventNotification(
                            notificationId = EVENT_NOTIFICATION_BASE_ID + (event.taskId % 1000).toInt(),
                            title = "下载完成",
                            text = event.fileName
                        )
                    }

                    is DownloadEvent.TaskFailed -> {
                        postEventNotification(
                            notificationId = EVENT_NOTIFICATION_BASE_ID + (event.taskId % 1000).toInt(),
                            title = "下载失败: ${event.fileName}",
                            text = event.reason
                        )
                    }

                    is DownloadEvent.ActiveCountChanged -> {
                        // Handled alongside live metrics below
                    }
                }
            }
        }

        // Observe active task progress and auto-stop service when idle
        serviceScope.launch {
            combine(
                store.observeAllTasks(),
                engine.metricsFlow,
                engine.activeCountFlow
            ) { bundles, metrics, activeCount ->
                Triple(bundles, metrics, activeCount)
            }.collect { (bundles, metrics, activeCount) ->
                val activeBundles = bundles.filter { it.task.status.isActive }
                if (activeCount == 0 && activeBundles.isEmpty()) {
                    // Brief grace window so completion notification posts cleanly
                    delay(400)
                    if (engine.activeCountFlow.value == 0) {
                        ServiceCompat.stopForeground(
                            this@DownloadForegroundService,
                            ServiceCompat.STOP_FOREGROUND_REMOVE
                        )
                        isStartedInForeground = false
                        stopSelf()
                    }
                    return@collect
                }

                val totalSpeed = metrics.values.sumOf { it.speedBytesPerSec }
                val knownSizeTasks = activeBundles.filter { it.task.totalBytes > 0L }
                val overallPercent = if (knownSizeTasks.isNotEmpty()) {
                    val sumTotal = knownSizeTasks.sumOf { it.task.totalBytes }
                    val sumDownloaded = knownSizeTasks.sumOf { bundle ->
                        metrics[bundle.task.id]?.liveDownloadedBytes ?: bundle.task.downloadedBytes
                    }
                    if (sumTotal > 0L) ((sumDownloaded * 100L) / sumTotal).toInt().coerceIn(0, 100)
                    else -1
                } else {
                    -1
                }

                val title = if (activeBundles.size == 1) {
                    activeBundles.first().task.fileName
                } else {
                    "正在下载 ${activeBundles.size.coerceAtLeast(activeCount)} 个任务"
                }

                val text = buildString {
                    append(Formatters.formatSpeed(totalSpeed))
                    if (overallPercent >= 0) {
                        append("  •  ")
                        append("$overallPercent%")
                    }
                }

                val notification = buildProgressNotification(title, text, overallPercent)
                if (!isStartedInForeground) {
                    promoteToForeground(notification)
                    isStartedInForeground = true
                } else {
                    notifyIfPermitted(FOREGROUND_NOTIFICATION_ID, notification)
                }
            }
        }
    }

    private fun promoteToForeground(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceCompat.startForeground(
                this,
                FOREGROUND_NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            startForeground(FOREGROUND_NOTIFICATION_ID, notification)
        }
    }

    private fun buildProgressNotification(
        title: String,
        text: String,
        progressPercent: Int
    ): Notification {
        val openAppIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val pauseAllIntent = PendingIntent.getBroadcast(
            this,
            1,
            Intent(this, DownloadActionReceiver::class.java).apply {
                action = DownloadActionReceiver.ACTION_PAUSE_ALL
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = NotificationCompat.Builder(this, CHANNEL_PROGRESS)
            .setSmallIcon(R.drawable.ic_download_notif)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openAppIntent)
            .addAction(0, "全部暂停", pauseAllIntent)
            .setPriority(NotificationCompat.PRIORITY_LOW)

        if (progressPercent in 0..100) {
            builder.setProgress(100, progressPercent, false)
        } else {
            builder.setProgress(0, 0, true)
        }
        return builder.build()
    }

    private fun postEventNotification(notificationId: Int, title: String, text: String) {
        val openAppIntent = PendingIntent.getActivity(
            this,
            notificationId,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(this, CHANNEL_EVENTS)
            .setSmallIcon(R.drawable.ic_download_notif)
            .setContentTitle(title)
            .setContentText(text)
            .setAutoCancel(true)
            .setContentIntent(openAppIntent)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .build()

        notifyIfPermitted(notificationId, notification)
    }

    private fun notifyIfPermitted(id: Int, notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return
        }
        NotificationManagerCompat.from(this).notify(id, notification)
    }

    private fun acquireWakeLock() {
        val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "TurboADM:DownloadWakeLock").apply {
            setReferenceCounted(false)
            acquire(2 * 60 * 60 * 1000L) // 2-hour safety cap
        }
    }

    private fun releaseWakeLock() {
        runCatching {
            if (wakeLock?.isHeld == true) {
                wakeLock?.release()
            }
        }
        wakeLock = null
    }

    companion object {
        const val CHANNEL_PROGRESS = "turbo_adm_progress"
        const val CHANNEL_EVENTS = "turbo_adm_events"
        private const val FOREGROUND_NOTIFICATION_ID = 1001
        private const val EVENT_NOTIFICATION_BASE_ID = 2000

        fun ensureNotificationChannels(context: Context) {
            val manager = context.getSystemService(NotificationManager::class.java) ?: return
            val progressChannel = NotificationChannel(
                CHANNEL_PROGRESS,
                context.getString(R.string.notif_channel_progress_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = context.getString(R.string.notif_channel_progress_desc)
                setShowBadge(false)
            }

            val eventsChannel = NotificationChannel(
                CHANNEL_EVENTS,
                context.getString(R.string.notif_channel_events_name),
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = context.getString(R.string.notif_channel_events_desc)
            }

            manager.createNotificationChannel(progressChannel)
            manager.createNotificationChannel(eventsChannel)
        }

        fun start(context: Context) {
            val intent = Intent(context, DownloadForegroundService::class.java)
            ContextCompat.startForegroundService(context, intent)
        }
    }
}
