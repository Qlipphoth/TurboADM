package com.turboadm.downloader.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.turboadm.downloader.data.model.DownloadSettings
import com.turboadm.downloader.data.model.DownloadTask
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "turbo_adm_settings"
)

class SettingsRepository(private val context: Context) {

    private object Keys {
        val DEFAULT_THREADS = intPreferencesKey("default_threads")
        val MAX_CONCURRENT_TASKS = intPreferencesKey("max_concurrent_tasks")
        val MAX_RETRIES = intPreferencesKey("max_retries")
        val WIFI_ONLY = booleanPreferencesKey("wifi_only")
    }

    val settingsFlow: Flow<DownloadSettings> = context.settingsDataStore.data.map { prefs ->
        DownloadSettings(
            defaultThreads = (prefs[Keys.DEFAULT_THREADS] ?: DownloadTask.DEFAULT_THREADS)
                .coerceIn(DownloadTask.MIN_THREADS, DownloadTask.MAX_THREADS),
            maxConcurrentTasks = (prefs[Keys.MAX_CONCURRENT_TASKS] ?: 3).coerceIn(1, 5),
            maxRetries = (prefs[Keys.MAX_RETRIES] ?: DownloadTask.DEFAULT_MAX_RETRIES)
                .coerceIn(0, 10),
            wifiOnly = prefs[Keys.WIFI_ONLY] ?: false
        )
    }

    suspend fun updateSettings(settings: DownloadSettings) {
        context.settingsDataStore.edit { prefs ->
            prefs[Keys.DEFAULT_THREADS] = settings.defaultThreads
                .coerceIn(DownloadTask.MIN_THREADS, DownloadTask.MAX_THREADS)
            prefs[Keys.MAX_CONCURRENT_TASKS] = settings.maxConcurrentTasks.coerceIn(1, 5)
            prefs[Keys.MAX_RETRIES] = settings.maxRetries.coerceIn(0, 10)
            prefs[Keys.WIFI_ONLY] = settings.wifiOnly
        }
    }
}
