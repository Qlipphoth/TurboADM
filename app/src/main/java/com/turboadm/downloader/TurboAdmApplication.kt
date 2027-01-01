package com.turboadm.downloader

import android.app.Application
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Environment
import com.turboadm.downloader.data.RoomDownloadStore
import com.turboadm.downloader.data.SettingsRepository
import com.turboadm.downloader.data.db.AppDatabase
import com.turboadm.downloader.data.model.DownloadSettings
import com.turboadm.downloader.engine.DownloadEngine
import com.turboadm.downloader.engine.DownloadStore
import com.turboadm.downloader.service.DownloadForegroundService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.TimeUnit

class TurboAdmApplication : Application() {

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val latestSettings = MutableStateFlow(DownloadSettings())

    lateinit var database: AppDatabase
        private set

    lateinit var downloadStore: DownloadStore
        private set

    lateinit var settingsRepository: SettingsRepository
        private set

    lateinit var okHttpClient: OkHttpClient
        private set

    lateinit var downloadEngine: DownloadEngine
        private set

    val defaultDownloadDir: File
        get() {
            val externalDir = getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
            val dir = externalDir ?: File(filesDir, "downloads")
            if (!dir.exists()) dir.mkdirs()
            return dir
        }

    override fun onCreate() {
        super.onCreate()
        DownloadForegroundService.ensureNotificationChannels(this)

        database = AppDatabase.getInstance(this)
        downloadStore = RoomDownloadStore(database.downloadDao())
        settingsRepository = SettingsRepository(this)

        val httpDispatcher = Dispatcher().apply {
            maxRequests = 64
            maxRequestsPerHost = 32
        }

        okHttpClient = OkHttpClient.Builder()
            .dispatcher(httpDispatcher)
            .connectionPool(ConnectionPool(32, 5, TimeUnit.MINUTES))
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .retryOnConnectionFailure(true)
            .build()

        downloadEngine = DownloadEngine(
            store = downloadStore,
            okHttpClient = okHttpClient,
            canDownloadNow = { isNetworkAllowedForDownload() }
        )

        // Sync settings -> engine concurrency limit
        appScope.launch {
            settingsRepository.settingsFlow.collect { settings ->
                latestSettings.value = settings
                downloadEngine.setMaxConcurrentTasks(settings.maxConcurrentTasks)
            }
        }

        // Recover any tasks interrupted by unexpected process termination
        appScope.launch {
            downloadEngine.recoverInterruptedTasks()
        }

        // Keep ForegroundService alive whenever downloads are active
        appScope.launch {
            downloadEngine.activeCountFlow.collect { activeCount ->
                if (activeCount > 0) {
                    runCatching { DownloadForegroundService.start(this@TurboAdmApplication) }
                }
            }
        }
    }

    private fun isNetworkAllowedForDownload(): Boolean {
        val cm = getSystemService(ConnectivityManager::class.java) ?: return true
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        val hasInternet = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        if (!hasInternet) return false
        if (latestSettings.value.wifiOnly) {
            return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
        }
        return true
    }
}
