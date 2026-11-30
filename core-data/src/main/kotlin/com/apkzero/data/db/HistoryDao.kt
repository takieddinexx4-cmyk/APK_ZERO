package com.apkzero.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface HistoryDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertScanSession(entity: ScanSessionEntity)

    @Query("SELECT * FROM scan_sessions WHERE sessionId = :sessionId LIMIT 1")
    suspend fun getScanSession(sessionId: String): ScanSessionEntity?

    @Query("SELECT * FROM scan_sessions ORDER BY createdAtEpochMs DESC")
    fun observeScanSessions(): Flow<List<ScanSessionEntity>>

    @Query("DELETE FROM scan_sessions WHERE sessionId = :sessionId")
    suspend fun deleteScanSession(sessionId: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertCleanupRecord(entity: CleanupRecordEntity)

    @Query("SELECT * FROM cleanup_records WHERE sessionId = :sessionId LIMIT 1")
    suspend fun getCleanupRecord(sessionId: String): CleanupRecordEntity?

    @Query("SELECT * FROM cleanup_records ORDER BY completedAtEpochMs DESC")
    fun observeCleanupRecords(): Flow<List<CleanupRecordEntity>>

    @Query("DELETE FROM cleanup_records WHERE sessionId = :sessionId")
    suspend fun deleteCleanupRecord(sessionId: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPendingPlan(entity: PendingPlanEntity)

    @Query("SELECT * FROM pending_plans WHERE sessionId = :sessionId LIMIT 1")
    suspend fun getPendingPlan(sessionId: String): PendingPlanEntity?

    @Query("DELETE FROM pending_plans WHERE sessionId = :sessionId")
    suspend fun deletePendingPlan(sessionId: String)

    @Query("SELECT COUNT(*) FROM scan_sessions")
    fun observeTotalScans(): Flow<Int>

    @Query("SELECT COUNT(*) FROM cleanup_records WHERE signatureVerified = 1")
    fun observeTotalCleaned(): Flow<Int>

    @Query("SELECT COALESCE(SUM(findingsRemoved), 0) FROM cleanup_records WHERE signatureVerified = 1")
    fun observeTotalAdsRemoved(): Flow<Int>

    @Query("SELECT COALESCE(SUM(CASE WHEN originalSizeBytes > cleanedSizeBytes THEN originalSizeBytes - cleanedSizeBytes ELSE 0 END), 0) FROM cleanup_records WHERE signatureVerified = 1")
    fun observeTotalBytesSaved(): Flow<Long>
}
