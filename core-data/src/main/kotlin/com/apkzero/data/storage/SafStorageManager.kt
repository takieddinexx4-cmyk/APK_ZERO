package com.apkzero.data.storage

import android.content.Context
import android.net.Uri
import android.os.StatFs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest

data class StorageUsageInfo(
    val backupsBytes: Long,
    val exportsBytes: Long,
    val tempBytes: Long,
    val availableBytes: Long
)

class SafStorageManager(private val context: Context) {

    val backupsRoot: File
        get() = File(context.filesDir, "backups").apply { mkdirs() }

    val exportsRoot: File
        get() = File(context.filesDir, "exports").apply { mkdirs() }

    val tempRoot: File
        get() = File(context.cacheDir, "apkzero_tmp").apply { mkdirs() }

    fun ensureFreeSpace(requiredBytes: Long) {
        val stat = StatFs(context.filesDir.absolutePath)
        val available = stat.availableBytes
        if (available < requiredBytes) {
            throw IOException(
                "Insufficient internal storage: need ${requiredBytes / (1024 * 1024)} MB, " +
                    "only ${available / (1024 * 1024)} MB available."
            )
        }
    }

    suspend fun copyUriToBackup(uri: Uri, sessionId: String, fileName: String): File =
        withContext(Dispatchers.IO) {
            val sessionDir = File(backupsRoot, sessionId).apply { mkdirs() }
            val safeName = fileName.replace(Regex("[^A-Za-z0-9._-]"), "_")
            val targetFile = File(sessionDir, safeName)
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(targetFile).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        output.write(buffer, 0, read)
                    }
                    output.fd.sync()
                }
            } ?: throw IOException("Unable to open input stream for selected URI.")
            ensureFreeSpace((targetFile.length() * 2.5).toLong())
            targetFile
        }

    suspend fun exportFileToUri(sourceFile: File, destinationUri: Uri): Long =
        withContext(Dispatchers.IO) {
            var written = 0L
            FileInputStream(sourceFile).use { input ->
                context.contentResolver.openOutputStream(destinationUri)?.use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        output.write(buffer, 0, read)
                        written += read
                    }
                    output.flush()
                } ?: throw IOException("Unable to open SAF output stream.")
            }
            written
        }

    fun prepareExportFile(sessionId: String, outputFileName: String): File {
        val dir = File(exportsRoot, sessionId).apply { mkdirs() }
        return File(dir, outputFileName.replace(Regex("[^A-Za-z0-9._-]"), "_"))
    }

    fun computeSha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    fun getStorageUsage(): StorageUsageInfo {
        val stat = StatFs(context.filesDir.absolutePath)
        return StorageUsageInfo(
            backupsBytes = directorySize(backupsRoot),
            exportsBytes = directorySize(exportsRoot),
            tempBytes = directorySize(tempRoot),
            availableBytes = stat.availableBytes
        )
    }

    fun clearTempFiles(): Long {
        val freed = directorySize(tempRoot)
        tempRoot.listFiles()?.forEach { it.deleteRecursively() }
        return freed
    }

    fun clearSessionFiles(sessionId: String) {
        File(backupsRoot, sessionId).deleteRecursively()
        File(exportsRoot, sessionId).deleteRecursively()
    }

    private fun directorySize(dir: File): Long {
        if (!dir.exists()) return 0L
        return dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }
}
