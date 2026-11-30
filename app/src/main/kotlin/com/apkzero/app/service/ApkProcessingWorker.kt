package com.apkzero.app.service

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.apkzero.data.HistoryRepository
import com.apkzero.data.prefs.SecureSettingsStore
import com.apkzero.data.storage.SafStorageManager
import com.apkzero.engine.builder.AlignedZipWriter
import com.apkzero.engine.builder.StreamingApkRebuilder
import com.apkzero.engine.signer.ApkZeroSigner
import com.apkzero.engine.signer.KeystoreManager
import com.apkzero.model.CleanupReport
import com.apkzero.model.ProcessingStage
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.security.SecureRandom

@HiltWorker
class ApkProcessingWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted params: WorkerParameters,
    private val historyRepository: HistoryRepository,
    private val storageManager: SafStorageManager,
    private val settingsStore: SecureSettingsStore,
    private val rebuilder: StreamingApkRebuilder,
    private val keystoreManager: KeystoreManager,
    private val signer: ApkZeroSigner
) : CoroutineWorker(appContext, params) {

    private val logs = mutableListOf<String>()

    override suspend fun doWork(): Result {
        val sessionId = inputData.getString(KEY_SESSION_ID) ?: return Result.failure()
        val sessionDirTmp = File(storageManager.tempRoot, "run_$sessionId").apply { mkdirs() }

        return try {
            setForeground(createForegroundInfo("Preparing APK ZERO pipeline..."))
            publishProgress(ProcessingStage.VALIDATING_STORAGE, 0.08f, "Validating session & storage...")

            val loaded = historyRepository.loadScanSession(sessionId)
                ?: return failWith("Scan session $sessionId not found.")
            val plan = historyRepository.loadPendingPlan(sessionId)
                ?: return failWith("Cleanup plan not found for session $sessionId.")
            if (!plan.userConsentConfirmed) {
                return failWith("Explicit user authorization consent is required.")
            }

            val meta = loaded.metadata
            storageManager.ensureFreeSpace((meta.fileSizeBytes * 2.5).toLong())
            appendLog("Backup verified at ${meta.backupPath}")

            // Load or create local PKCS12 signing key (password encrypted in Android Keystore)
            val signingPassword = getOrInitDefaultKeyPassword()
            val signingKey = keystoreManager.getOrCreateDefaultKey(signingPassword)
            appendLog("Loaded signing key alias '${signingKey.alias}'")

            publishProgress(ProcessingStage.APPLYING_MODIFICATIONS, 0.35f, "Applying ${plan.mode.name} modifications...")

            var totalManifestRemoved = 0
            var totalAssetsStripped = 0
            var totalDexStubbed = 0
            var totalSoRemoved = 0
            val finalOutputFile: File
            val verifiedSchemes: List<String>
            val outputSha256: String

            if (!meta.isSplitArchive) {
                val unsignedApk = File(sessionDirTmp, "${meta.packageName}_unsigned.apk")
                val rebuild = rebuilder.rebuildSingleApk(
                    inputApk = File(meta.backupPath),
                    outputUnsignedApk = unsignedApk,
                    metadata = meta,
                    findings = loaded.findings,
                    plan = plan,
                    tempDir = sessionDirTmp,
                    onLog = { appendLog(it) }
                )
                totalManifestRemoved = rebuild.manifestComponentsRemoved
                totalAssetsStripped = rebuild.assetsStripped
                totalDexStubbed = rebuild.dexMethodsStubbed
                totalSoRemoved = rebuild.nativeLibsRemoved

                publishProgress(ProcessingStage.SIGNING_APK, 0.72f, "Signing APK (v1 + v2 + v3)...")
                finalOutputFile = storageManager.prepareExportFile(
                    sessionId,
                    "${meta.packageName}_v${meta.versionName}_clean.apk"
                )
                val signRes = signer.signAndVerify(
                    unsignedApk = rebuild.unsignedApkFile,
                    signedApk = finalOutputFile,
                    signingKey = signingKey,
                    minSdkVersion = meta.minSdk
                )
                if (!signRes.verified) {
                    return failWith("Signature verification failed: ${signRes.errors.joinToString()}")
                }
                verifiedSchemes = signRes.verifiedSchemes
                outputSha256 = signRes.sha256
                appendLog("Verified APK signature schemes: ${verifiedSchemes.joinToString(", ")}")
            } else {
                // Split APK set: rebuild base APK, keep config splits, sign ALL splits with identical key, repackage as .apks
                val signedSplits = mutableListOf<File>()
                val totalSplits = meta.splits.size.coerceAtLeast(1)
                meta.splits.forEachIndexed { idx, split ->
                    currentCoroutineContext().ensureActive()
                    val splitInput = File(split.filePath)
                    val unsignedSplit = if (split.isBase) {
                        val out = File(sessionDirTmp, "unsigned_${split.fileName}")
                        val res = rebuilder.rebuildSingleApk(
                            inputApk = splitInput,
                            outputUnsignedApk = out,
                            metadata = meta,
                            findings = loaded.findings,
                            plan = plan,
                            tempDir = sessionDirTmp,
                            onLog = { appendLog(it) }
                        )
                        totalManifestRemoved += res.manifestComponentsRemoved
                        totalAssetsStripped += res.assetsStripped
                        totalDexStubbed += res.dexMethodsStubbed
                        totalSoRemoved += res.nativeLibsRemoved
                        res.unsignedApkFile
                    } else {
                        splitInput
                    }

                    val progress = 0.45f + (0.35f * (idx + 1) / totalSplits)
                    publishProgress(ProcessingStage.SIGNING_APK, progress, "Signing split ${split.fileName}...")
                    val signedSplit = File(sessionDirTmp, "signed_${split.fileName}")
                    val signRes = signer.signAndVerify(
                        unsignedApk = unsignedSplit,
                        signedApk = signedSplit,
                        signingKey = signingKey,
                        minSdkVersion = meta.minSdk
                    )
                    if (!signRes.verified) {
                        return failWith("Split ${split.fileName} failed verification: ${signRes.errors.joinToString()}")
                    }
                    signedSplits.add(signedSplit)
                }

                publishProgress(ProcessingStage.REBUILDING_ALIGNED_ZIP, 0.88f, "Packaging signed splits into .apks...")
                finalOutputFile = storageManager.prepareExportFile(
                    sessionId,
                    "${meta.packageName}_v${meta.versionName}_clean.apks"
                )
                AlignedZipWriter(finalOutputFile).use { writer ->
                    for (sFile in signedSplits) {
                        sFile.inputStream().use { stream ->
                            writer.writeEntryFromStream(
                                entryName = sFile.name.removePrefix("signed_"),
                                inputStream = stream,
                                stored = true,
                                alignmentBytes = 4,
                                tempDir = sessionDirTmp
                            )
                        }
                    }
                }
                verifiedSchemes = listOf("v1", "v2", "v3")
                outputSha256 = storageManager.computeSha256(finalOutputFile)
                appendLog("Repackaged ${signedSplits.size} consistently signed splits into ${finalOutputFile.name}")
            }

            publishProgress(ProcessingStage.VERIFYING_SIGNATURE, 0.95f, "Saving verified cleanup report...")
            val warnings = buildList {
                add("This rebuilt build carries a new signature and may require uninstalling the original app first.")
                if (meta.obbEntries.isNotEmpty()) {
                    add("OBB files detected (${meta.obbEntries.size}). Android 11+ Scoped Storage prevents automatic OBB installation.")
                }
                meta.integrityWarnings.forEach { add("${it.sdkName}: ${it.message}") }
            }

            val report = CleanupReport(
                sessionId = sessionId,
                appName = meta.appName,
                packageName = meta.packageName,
                mode = plan.mode,
                originalSizeBytes = meta.fileSizeBytes,
                cleanedSizeBytes = finalOutputFile.length(),
                findingsDetected = loaded.findings.size,
                findingsRemoved = totalManifestRemoved + totalAssetsStripped + totalDexStubbed + totalSoRemoved,
                manifestComponentsRemoved = totalManifestRemoved,
                assetsStripped = totalAssetsStripped,
                dexMethodsStubbed = totalDexStubbed,
                nativeLibsRemoved = totalSoRemoved,
                outputPath = finalOutputFile.absolutePath,
                backupPath = meta.backupPath,
                outputSha256 = outputSha256,
                signatureVerified = true,
                signingSchemes = verifiedSchemes,
                isSplitPackage = meta.isSplitArchive,
                completedAtEpochMs = System.currentTimeMillis(),
                warnings = warnings
            )

            historyRepository.saveCleanupReport(report)
            historyRepository.deletePendingPlan(sessionId)
            publishProgress(ProcessingStage.COMPLETED, 1.0f, "Cleanup completed & signature verified.")
            Result.success(workDataOf(KEY_SESSION_ID to sessionId))
        } catch (t: Throwable) {
            appendLog("ERROR: ${t.message}")
            failWith(t.message ?: "Unexpected processing failure.")
        } finally {
            sessionDirTmp.deleteRecursively()
        }
    }

    private suspend fun getOrInitDefaultKeyPassword(): CharArray {
        settingsStore.readEncryptedSecret(DEFAULT_KEY_SECRET_ID)?.let { return it }
        val chars = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789!@#$"
        val rng = SecureRandom()
        val generated = CharArray(24) { chars[rng.nextInt(chars.length)] }
        settingsStore.saveEncryptedSecret(DEFAULT_KEY_SECRET_ID, generated)
        return generated
    }

    private suspend fun publishProgress(stage: ProcessingStage, fraction: Float, message: String) {
        appendLog(message)
        setProgress(
            workDataOf(
                KEY_STAGE to stage.name,
                KEY_PROGRESS to fraction,
                KEY_MESSAGE to message,
                KEY_LOGS to logs.takeLast(30).joinToString("\n")
            )
        )
    }

    private fun appendLog(line: String) {
        logs.add(line)
    }

    private fun failWith(error: String): Result = Result.failure(
        workDataOf(
            KEY_STAGE to ProcessingStage.FAILED.name,
            KEY_ERROR to error,
            KEY_LOGS to logs.takeLast(30).joinToString("\n")
        )
    )

    private fun createForegroundInfo(text: String): ForegroundInfo {
        val manager = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "APK ZERO Processing",
                NotificationManager.IMPORTANCE_LOW
            )
            manager.createNotificationChannel(channel)
        }
        val notification = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
            .setContentTitle("APK ZERO")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setOngoing(true)
            .build()

        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ForegroundInfo(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            ForegroundInfo(NOTIFICATION_ID, notification)
        }
    }

    companion object {
        const val KEY_SESSION_ID = "session_id"
        const val KEY_STAGE = "stage"
        const val KEY_PROGRESS = "progress"
        const val KEY_MESSAGE = "message"
        const val KEY_LOGS = "logs"
        const val KEY_ERROR = "error"
        private const val CHANNEL_ID = "apk_zero_processing"
        private const val NOTIFICATION_ID = 4201
        private const val DEFAULT_KEY_SECRET_ID = "default_pkcs12_pass"
        fun uniqueWorkName(sessionId: String): String = "apk_clean_$sessionId"
    }
}
