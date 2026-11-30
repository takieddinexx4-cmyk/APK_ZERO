package com.apkzero.data.db

import androidx.room.Database
import androidx.room.RoomDatabase

@Database(
    entities = [
        ScanSessionEntity::class,
        CleanupRecordEntity::class,
        PendingPlanEntity::class
    ],
    version = 1,
    exportSchema = false
)
abstract class ApkZeroDatabase : RoomDatabase() {
    abstract fun historyDao(): HistoryDao
}
