package com.apkzero.app

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.apkzero.app.navigation.ApkZeroNavHost
import com.apkzero.app.viewmodel.ApkZeroViewModel
import com.apkzero.design.theme.ApkZeroTheme
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class MainActivity : AppCompatActivity() {

    private val viewModel: ApkZeroViewModel by viewModels()
    private var pendingImportCallback: ((String) -> Unit)? = null
    private var pendingExportSourcePath: String? = null

    private val openApkLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            viewModel.importAndAnalyzeUri(uri) { sessionId ->
                pendingImportCallback?.invoke(sessionId)
                pendingImportCallback = null
            }
        }
    }

    private val exportSafLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/vnd.android.package-archive")
    ) { uri: Uri? ->
        val src = pendingExportSourcePath
        if (uri != null && !src.isNullOrBlank()) {
            viewModel.exportFileToSaf(src, uri)
        }
        pendingExportSourcePath = null
    }

    private val importSignatureLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            viewModel.updateSignatureDatabase(uri)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handleIncomingIntent(intent)

        setContent {
            val settings by viewModel.settings.collectAsStateWithLifecycle()
            val message by viewModel.userMessage.collectAsStateWithLifecycle()

            LaunchedEffect(message) {
                if (!message.isNullOrBlank()) {
                    Toast.makeText(this@MainActivity, message, Toast.LENGTH_LONG).show()
                    viewModel.clearUserMessage()
                }
            }

            ApkZeroTheme(themeMode = settings.themeMode) {
                ApkZeroNavHost(
                    viewModel = viewModel,
                    onPickApk = { onReady ->
                        pendingImportCallback = onReady
                        openApkLauncher.launch(
                            arrayOf(
                                "application/vnd.android.package-archive",
                                "application/zip",
                                "application/octet-stream",
                                "*/*"
                            )
                        )
                    },
                    onExportFile = { sourcePath, suggestedName ->
                        pendingExportSourcePath = sourcePath
                        exportSafLauncher.launch(suggestedName)
                    },
                    onPickSignatureJson = {
                        importSignatureLauncher.launch(arrayOf("application/json", "*/*"))
                    }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(intent: Intent?) {
        val uri: Uri? = when (intent?.action) {
            Intent.ACTION_VIEW -> intent.data
            Intent.ACTION_SEND -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra(Intent.EXTRA_STREAM)
            }
            else -> null
        }
        if (uri != null) {
            viewModel.importAndAnalyzeUri(uri) { }
        }
    }
}
