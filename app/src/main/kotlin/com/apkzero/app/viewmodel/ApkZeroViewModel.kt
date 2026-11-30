package com.apkzero.app.viewmodel

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.FileProvider
import androidx.core.os.LocaleListCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.apkzero.app.install.ApkSessionInstaller
import com.apkzero.app.service.ApkProcessingWorker
import com.apkzero.data.HistoryRepository
import com.apkzero.data.LoadedScanSession
import com.apkzero.data.db.CleanupRecordEntity
import com.apkzero.data.db.ScanSessionEntity
import com.apkzero.data.prefs.SecureSettingsStore
import com.apkzero.data.signatures.SignatureRepository
import com.apkzero.data.storage.SafStorageManager
import com.apkzero.data.storage.StorageUsageInfo
import com.apkzero.engine.dependency.DependencyGraphAnalyzer
import com.apkzero.engine.detector.MultiSignalAdDetector
import com.apkzero.engine.importer.ApkImporter
import com.apkzero.model.AppSettings
import com.apkzero.model.CleanupMode
import com.apkzero.model.CleanupPlan
import com.apkzero.model.CleanupReport
import com.apkzero.model.DashboardStats
import com.apkzero.model.ProcessingStage
import com.apkzero.model.ProcessingState
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.File
import java.util.UUID
import javax.inject.Inject

@HiltViewModel
class ApkZeroViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val historyRepository: HistoryRepository,
    private val settingsStore: SecureSettingsStore,
    private val storageManager: SafStorageManager,
    private val signatureRepository: SignatureRepository,
    private val apkImporter: ApkImporter,
    private val adDetector: MultiSignalAdDetector,
    private val dependencyAnalyzer: DependencyGraphAnalyzer
) : ViewModel() {

    val dashboardStats: StateFlow<DashboardStats> = historyRepository.observeDashboardStats()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), DashboardStats())

    val scanHistory: StateFlow<List<ScanSessionEntity>> = historyRepository.observeScanSessions()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val cleanupHistory: StateFlow<List<CleanupRecordEntity>> = historyRepository.observeCleanupRecords()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val settings: StateFlow<AppSettings> = settingsStore.settingsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), AppSettings())

    private val _currentSession = MutableStateFlow<LoadedScanSession?>(null)
    val currentSession: StateFlow<LoadedScanSession?> = _currentSession.asStateFlow()

    private val _currentReport = MutableStateFlow<CleanupReport?>(null)
    val currentReport: StateFlow<CleanupReport?> = _currentReport.asStateFlow()

    private val _isImporting = MutableStateFlow(false)
    val isImporting: StateFlow<Boolean> = _isImporting.asStateFlow()

    private val _filteredFalsePositives = MutableStateFlow(0)
    val filteredFalsePositives: StateFlow<Int> = _filteredFalsePositives.asStateFlow()

    private val _processingState = MutableStateFlow(
        ProcessingState("", ProcessingStage.IDLE, 0f, "Ready")
    )
    val processingState: StateFlow<ProcessingState> = _processingState.asStateFlow()

    private val _storageUsage = MutableStateFlow(storageManager.getStorageUsage())
    val storageUsage: StateFlow<StorageUsageInfo> = _storageUsage.asStateFlow()

    private val _userMessage = MutableStateFlow<String?>(null)
    val userMessage: StateFlow<String?> = _userMessage.asStateFlow()

    fun clearUserMessage() {
        _userMessage.value = null
    }

    fun importAndAnalyzeUri(uri: Uri, onReady: (String) -> Unit) {
        viewModelScope.launch {
            _isImporting.value = true
            try {
                val sessionId = UUID.randomUUID().toString().take(12)
                val fileName = resolveFileName(uri) ?: "imported_$sessionId.apk"
                val backupFile = storageManager.copyUriToBackup(uri, sessionId, fileName)
                val workDir = File(storageManager.tempRoot, "inspect_$sessionId").apply { mkdirs() }
                val rawMetadata = apkImporter.inspectArchive(sessionId, backupFile, workDir)
                val targetApkForScan = if (rawMetadata.isSplitArchive) {
                    val base = rawMetadata.splits.firstOrNull { it.isBase }?.filePath ?: rawMetadata.backupPath
                    File(base)
                } else {
                    backupFile
                }

                val sigDb = signatureRepository.loadActiveDatabase()
                val detection = adDetector.scanApk(targetApkForScan, rawMetadata, sigDb)
                val (scoredFindings, graph) = dependencyAnalyzer.analyze(
                    apkFile = targetApkForScan,
                    findings = detection.findings,
                    targetSdk = rawMetadata.targetSdk
                )
                val finalMeta = rawMetadata.copy(integrityWarnings = detection.integrityWarnings)
                historyRepository.saveScanSession(finalMeta, scoredFindings, graph)

                _filteredFalsePositives.value = detection.filteredFalsePositives
                _currentSession.value = LoadedScanSession(finalMeta, scoredFindings, graph)
                refreshStorageUsage()
                onReady(sessionId)
            } catch (t: Throwable) {
                _userMessage.value = "Import failed: ${t.message}"
            } finally {
                _isImporting.value = false
            }
        }
    }

    fun loadSession(sessionId: String) {
        viewModelScope.launch {
            _currentSession.value = historyRepository.loadScanSession(sessionId)
            _currentReport.value = historyRepository.loadCleanupReport(sessionId)
        }
    }

    fun isSafeModeEligible(findingId: String): Boolean {
        val finding = _currentSession.value?.findings?.firstOrNull { it.id == findingId } ?: return false
        return dependencyAnalyzer.isSafeModeEligible(finding)
    }

    fun startCleanup(plan: CleanupPlan, onEnqueued: () -> Unit) {
        viewModelScope.launch {
            historyRepository.savePendingPlan(plan)
            val request = OneTimeWorkRequestBuilder<ApkProcessingWorker>()
                .setInputData(workDataOf(ApkProcessingWorker.KEY_SESSION_ID to plan.sessionId))
                .build()

            val wm = WorkManager.getInstance(context)
            val workName = ApkProcessingWorker.uniqueWorkName(plan.sessionId)
            wm.enqueueUniqueWork(workName, ExistingWorkPolicy.REPLACE, request)

            _processingState.value = ProcessingState(
                sessionId = plan.sessionId,
                stage = ProcessingStage.VALIDATING_STORAGE,
                progressFraction = 0.05f,
                statusMessage = "Queued background processing..."
            )
            observeWork(plan.sessionId)
            onEnqueued()
        }
    }

    fun observeWork(sessionId: String) {
        val wm = WorkManager.getInstance(context)
        val workName = ApkProcessingWorker.uniqueWorkName(sessionId)
        viewModelScope.launch {
            wm.getWorkInfosForUniqueWorkFlow(workName).collect { infos ->
                val info = infos.firstOrNull() ?: return@collect
                val progress = info.progress
                val stageStr = progress.getString(ApkProcessingWorker.KEY_STAGE)
                val stage = runCatching { ProcessingStage.valueOf(stageStr ?: "") }.getOrNull()
                    ?: when (info.state) {
                        WorkInfo.State.SUCCEEDED -> ProcessingStage.COMPLETED
                        WorkInfo.State.FAILED -> ProcessingStage.FAILED
                        WorkInfo.State.CANCELLED -> ProcessingStage.CANCELLED
                        else -> ProcessingStage.APPLYING_MODIFICATIONS
                    }
                val logsText = progress.getString(ApkProcessingWorker.KEY_LOGS)
                    ?: info.outputData.getString(ApkProcessingWorker.KEY_LOGS).orEmpty()
                val errMsg = info.outputData.getString(ApkProcessingWorker.KEY_ERROR)

                _processingState.value = ProcessingState(
                    sessionId = sessionId,
                    stage = stage,
                    progressFraction = if (stage == ProcessingStage.COMPLETED) 1f else progress.getFloat(ApkProcessingWorker.KEY_PROGRESS, 0.2f),
                    statusMessage = progress.getString(ApkProcessingWorker.KEY_MESSAGE) ?: stage.name,
                    logs = logsText.lines().filter { it.isNotBlank() },
                    errorMessage = errMsg
                )

                if (info.state == WorkInfo.State.SUCCEEDED) {
                    _currentReport.value = historyRepository.loadCleanupReport(sessionId)
                    refreshStorageUsage()
                }
            }
        }
    }

    fun cancelCleanup(sessionId: String) {
        WorkManager.getInstance(context).cancelUniqueWork(ApkProcessingWorker.uniqueWorkName(sessionId))
        _processingState.value = _processingState.value.copy(
            stage = ProcessingStage.CANCELLED,
            statusMessage = "Cancelled by user."
        )
    }

    fun exportFileToSaf(sourcePath: String, destinationUri: Uri) {
        viewModelScope.launch {
            runCatching {
                storageManager.exportFileToUri(File(sourcePath), destinationUri)
            }.onSuccess { bytes ->
                _userMessage.value = "Exported ${bytes / 1024} KB successfully."
            }.onFailure { err ->
                _userMessage.value = "Export failed: ${err.message}"
            }
        }
    }

    fun shareOutputFile(filePath: String) {
        runCatching {
            val file = File(filePath)
            val contentUri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "application/vnd.android.package-archive"
                putExtra(Intent.EXTRA_STREAM, contentUri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(Intent.createChooser(intent, "Share Cleaned APK").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.onFailure {
            _userMessage.value = "Share failed: ${it.message}"
        }
    }

    fun installOutputFile(filePath: String, isSplitArchive: Boolean) {
        viewModelScope.launch {
            val installer = ApkSessionInstaller(context)
            installer.installPackage(File(filePath), isSplitArchive)
                .onFailure { _userMessage.value = it.message }
        }
    }

    fun deleteSession(sessionId: String) {
        viewModelScope.launch {
            historyRepository.deleteSession(sessionId)
            storageManager.clearSessionFiles(sessionId)
            refreshStorageUsage()
            _userMessage.value = "Session deleted."
        }
    }

    fun setThemeMode(mode: String) {
        viewModelScope.launch { settingsStore.updateThemeMode(mode) }
    }

    fun setLanguage(tag: String) {
        viewModelScope.launch {
            settingsStore.updateLanguageTag(tag)
            AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(tag))
        }
    }

    fun setDefaultMode(mode: CleanupMode) {
        viewModelScope.launch { settingsStore.updateDefaultCleanupMode(mode) }
    }

    fun updateSignatureDatabase(uri: Uri) {
        viewModelScope.launch {
            signatureRepository.updateFromUri(uri)
                .onSuccess { db -> _userMessage.value = "Updated signatures to v${db.dbVersion} (${db.networks.size} networks)." }
                .onFailure { err -> _userMessage.value = "Update failed: ${err.message}" }
        }
    }

    fun rollbackSignatureDatabase() {
        viewModelScope.launch {
            signatureRepository.rollback()
                .onSuccess { db -> _userMessage.value = "Rolled back signatures to v${db.dbVersion}." }
                .onFailure { err -> _userMessage.value = err.message }
        }
    }

    fun canRollbackSignatures(): Boolean = signatureRepository.canRollback()

    fun clearTempStorage() {
        val freed = storageManager.clearTempFiles()
        refreshStorageUsage()
        _userMessage.value = "Freed ${freed / 1024} KB of temporary cache."
    }

    fun refreshStorageUsage() {
        _storageUsage.value = storageManager.getStorageUsage()
    }

    private fun resolveFileName(uri: Uri): String? {
        return context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (idx >= 0 && cursor.moveToFirst()) cursor.getString(idx) else null
        }
    }
}
