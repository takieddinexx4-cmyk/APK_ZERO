package com.apkzero.data

import com.apkzero.data.db.CleanupRecordEntity
import com.apkzero.data.db.HistoryDao
import com.apkzero.data.db.PendingPlanEntity
import com.apkzero.data.db.ScanSessionEntity
import com.apkzero.model.AdFinding
import com.apkzero.model.ApkMetadata
import com.apkzero.model.CleanupPlan
import com.apkzero.model.CleanupReport
import com.apkzero.model.DashboardStats
import com.apkzero.model.DependencyGraph
import com.apkzero.model.RiskLevel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

data class LoadedScanSession(
    val metadata: ApkMetadata,
    val findings: List<AdFinding>,
    val dependencyGraph: DependencyGraph
)

class HistoryRepository(
    private val dao: HistoryDao,
    private val json: Json = Json { ignoreUnknownKeys = true }
) {

    fun observeDashboardStats(): Flow<DashboardStats> = combine(
        dao.observeTotalScans(),
        dao.observeTotalCleaned(),
        dao.observeTotalAdsRemoved(),
        dao.observeTotalBytesSaved()
    ) { scans, cleaned, adsRemoved, bytesSaved ->
        DashboardStats(
            totalScans = scans,
            totalCleaned = cleaned,
            totalAdsRemoved = adsRemoved,
            totalBytesSaved = bytesSaved
        )
    }

    fun observeScanSessions(): Flow<List<ScanSessionEntity>> = dao.observeScanSessions()

    fun observeCleanupRecords(): Flow<List<CleanupRecordEntity>> = dao.observeCleanupRecords()

    suspend fun saveScanSession(
        metadata: ApkMetadata,
        findings: List<AdFinding>,
        dependencyGraph: DependencyGraph
    ) {
        val entity = ScanSessionEntity(
            sessionId = metadata.sessionId,
            appName = metadata.appName,
            packageName = metadata.packageName,
            versionName = metadata.versionName,
            versionCode = metadata.versionCode,
            fileSizeBytes = metadata.fileSizeBytes,
            backupPath = metadata.backupPath,
            isSplitArchive = metadata.isSplitArchive,
            findingsCount = findings.size,
            highRiskCount = findings.count { it.riskLevel == RiskLevel.HIGH },
            metadataJson = json.encodeToString(ApkMetadata.serializer(), metadata),
            findingsJson = json.encodeToString(ListSerializer(AdFinding.serializer()), findings),
            dependencyGraphJson = json.encodeToString(DependencyGraph.serializer(), dependencyGraph),
            createdAtEpochMs = System.currentTimeMillis()
        )
        dao.upsertScanSession(entity)
    }

    suspend fun loadScanSession(sessionId: String): LoadedScanSession? {
        val entity = dao.getScanSession(sessionId) ?: return null
        return LoadedScanSession(
            metadata = json.decodeFromString(ApkMetadata.serializer(), entity.metadataJson),
            findings = json.decodeFromString(ListSerializer(AdFinding.serializer()), entity.findingsJson),
            dependencyGraph = json.decodeFromString(DependencyGraph.serializer(), entity.dependencyGraphJson)
        )
    }

    suspend fun savePendingPlan(plan: CleanupPlan) {
        dao.upsertPendingPlan(
            PendingPlanEntity(
                sessionId = plan.sessionId,
                planJson = json.encodeToString(CleanupPlan.serializer(), plan),
                createdAtEpochMs = System.currentTimeMillis()
            )
        )
    }

    suspend fun loadPendingPlan(sessionId: String): CleanupPlan? {
        val entity = dao.getPendingPlan(sessionId) ?: return null
        return json.decodeFromString(CleanupPlan.serializer(), entity.planJson)
    }

    suspend fun deletePendingPlan(sessionId: String) = dao.deletePendingPlan(sessionId)

    suspend fun saveCleanupReport(report: CleanupReport) {
        dao.upsertCleanupRecord(
            CleanupRecordEntity(
                sessionId = report.sessionId,
                appName = report.appName,
                packageName = report.packageName,
                mode = report.mode.name,
                originalSizeBytes = report.originalSizeBytes,
                cleanedSizeBytes = report.cleanedSizeBytes,
                findingsDetected = report.findingsDetected,
                findingsRemoved = report.findingsRemoved,
                outputPath = report.outputPath,
                backupPath = report.backupPath,
                outputSha256 = report.outputSha256,
                signatureVerified = report.signatureVerified,
                reportJson = json.encodeToString(CleanupReport.serializer(), report),
                completedAtEpochMs = report.completedAtEpochMs
            )
        )
    }

    suspend fun loadCleanupReport(sessionId: String): CleanupReport? {
        val entity = dao.getCleanupRecord(sessionId) ?: return null
        return json.decodeFromString(CleanupReport.serializer(), entity.reportJson)
    }

    suspend fun deleteSession(sessionId: String) {
        dao.deleteScanSession(sessionId)
        dao.deleteCleanupRecord(sessionId)
        dao.deletePendingPlan(sessionId)
    }
}
