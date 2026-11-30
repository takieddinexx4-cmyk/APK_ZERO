package com.apkzero.data.db

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "scan_sessions")
data class ScanSessionEntity(
    @PrimaryKey val sessionId: String,
    val appName: String,
    val packageName: String,
    val versionName: String,
    val versionCode: Long,
    val fileSizeBytes: Long,
    val backupPath: String,
    val isSplitArchive: Boolean,
    val findingsCount: Int,
    val highRiskCount: Int,
    val metadataJson: String,
    val findingsJson: String,
    val dependencyGraphJson: String,
    val createdAtEpochMs: Long
)

@Entity(tableName = "cleanup_records")
data class CleanupRecordEntity(
    @PrimaryKey val sessionId: String,
    val appName: String,
    val packageName: String,
    val mode: String,
    val originalSizeBytes: Long,
    val cleanedSizeBytes: Long,
    val findingsDetected: Int,
    val findingsRemoved: Int,
    val outputPath: String,
    val backupPath: String,
    val outputSha256: String,
    val signatureVerified: Boolean,
    val reportJson: String,
    val completedAtEpochMs: Long
)

@Entity(tableName = "pending_plans")
data class PendingPlanEntity(
    @PrimaryKey val sessionId: String,
    val planJson: String,
    val createdAtEpochMs: Long
)
