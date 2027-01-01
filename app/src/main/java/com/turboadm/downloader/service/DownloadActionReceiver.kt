package com.turboadm.downloader.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.turboadm.downloader.TurboAdmApplication
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class DownloadActionReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as? TurboAdmApplication ?: return
        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                when (intent.action) {
                    ACTION_PAUSE_ALL -> app.downloadEngine.pauseAll()
                    ACTION_RESUME_ALL -> app.downloadEngine.resumeAll()
                }
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {
        const val ACTION_PAUSE_ALL = "com.turboadm.downloader.action.PAUSE_ALL"
        const val ACTION_RESUME_ALL = "com.turboadm.downloader.action.RESUME_ALL"
    }
}
