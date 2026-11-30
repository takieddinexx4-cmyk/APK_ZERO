package com.apkzero.app.install

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.util.zip.ZipFile

class InstallResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirmIntent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(Intent.EXTRA_INTENT)
                }
                confirmIntent?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                if (confirmIntent != null) context.startActivity(confirmIntent)
            }
            PackageInstaller.STATUS_SUCCESS -> {
                Toast.makeText(context, "APK ZERO: Package installed successfully.", Toast.LENGTH_LONG).show()
            }
            else -> {
                val msg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "Installation failed ($status)"
                Toast.makeText(context, "APK ZERO: $msg", Toast.LENGTH_LONG).show()
            }
        }
    }
}

class ApkSessionInstaller(private val context: Context) {

    fun canInstallPackages(): Boolean = context.packageManager.canRequestPackageInstalls()

    fun openInstallPermissionSettings() {
        val intent = Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:${context.packageName}")
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }

    suspend fun installPackage(packageFile: File, isSplitArchive: Boolean): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                if (!canInstallPackages()) {
                    openInstallPermissionSettings()
                    throw IllegalStateException("Enable 'Install unknown apps' permission for APK ZERO and try again.")
                }

                val installer = context.packageManager.packageInstaller
                val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
                val sessionId = installer.createSession(params)
                val session = installer.openSession(sessionId)

                try {
                    if (!isSplitArchive) {
                        streamApkToSession(session, packageFile.name, packageFile)
                    } else {
                        ZipFile(packageFile).use { zip ->
                            val entries = zip.entries()
                            var idx = 0
                            while (entries.hasMoreElements()) {
                                val entry = entries.nextElement()
                                if (!entry.isDirectory && entry.name.endsWith(".apk", ignoreCase = true)) {
                                    session.openWrite("split_${idx++}_${entry.name.substringAfterLast('/')}", 0, entry.size).use { out ->
                                        zip.getInputStream(entry).use { input -> input.copyTo(out, 64 * 1024) }
                                        session.fsync(out)
                                    }
                                }
                            }
                        }
                    }

                    // Explicit Intent + FLAG_MUTABLE required on Android 14+ (API 34+)
                    val callbackIntent = Intent(context, InstallResultReceiver::class.java).apply {
                        setPackage(context.packageName)
                    }
                    val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
                    } else {
                        PendingIntent.FLAG_UPDATE_CURRENT
                    }
                    val pendingIntent = PendingIntent.getBroadcast(context, sessionId, callbackIntent, flags)
                    session.commit(pendingIntent.intentSender)
                } catch (t: Throwable) {
                    session.abandon()
                    throw t
                } finally {
                    session.close()
                }
            }
        }

    private fun streamApkToSession(session: PackageInstaller.Session, name: String, file: File) {
        session.openWrite(name, 0, file.length()).use { out ->
            FileInputStream(file).use { input -> input.copyTo(out, 64 * 1024) }
            session.fsync(out)
        }
    }
}
