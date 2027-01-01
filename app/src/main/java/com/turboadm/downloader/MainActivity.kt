package com.turboadm.downloader

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.turboadm.downloader.ui.DownloadViewModel
import com.turboadm.downloader.ui.MainScreen
import com.turboadm.downloader.ui.theme.TurboAdmTheme
import java.io.File

class MainActivity : ComponentActivity() {

    private val viewModel: DownloadViewModel by viewModels {
        DownloadViewModel.Factory(application as TurboAdmApplication)
    }

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* User choice handled gracefully in DownloadForegroundService */ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        requestNotificationPermissionIfNeeded()
        handleIncomingIntent(intent)

        setContent {
            TurboAdmTheme {
                MainScreen(
                    viewModel = viewModel,
                    onOpenFile = ::openDownloadedFile
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent?.action == Intent.ACTION_SEND && intent.type == "text/plain") {
            val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT)?.trim()
            if (!sharedText.isNullOrBlank()) {
                val extracted = extractHttpUrl(sharedText) ?: sharedText
                viewModel.setPrefilledUrl(extracted)
            }
        }
    }

    private fun extractHttpUrl(text: String): String? {
        val match = Regex("""https?://\S+""", RegexOption.IGNORE_CASE).find(text)
        return match?.value
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    private fun openDownloadedFile(savePath: String, mimeType: String?) {
        val file = File(savePath)
        if (!file.exists()) {
            Toast.makeText(this, "文件不存在或已被移动", Toast.LENGTH_SHORT).show()
            return
        }
        val uri = runCatching {
            FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
        }.getOrElse {
            Toast.makeText(this, "无法打开文件: ${it.message}", Toast.LENGTH_SHORT).show()
            return
        }

        val viewIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mimeType ?: "*/*")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }

        runCatching {
            startActivity(Intent.createChooser(viewIntent, "选择应用打开"))
        }.onFailure {
            Toast.makeText(this, "没有找到可打开此文件的应用", Toast.LENGTH_SHORT).show()
        }
    }
}
