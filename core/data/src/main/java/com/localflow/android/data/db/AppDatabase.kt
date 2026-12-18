package com.localflow.android.data.db

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.migration.Migration

/**
 * Room schema version 1. Future schema changes must add a [Migration] to [MIGRATIONS] and be covered
 * by a migration test; destructive fallback is intentionally not enabled.
 */
@Database(
    entities = [IpRuleEntity::class, AppRuleEntity::class, DiagnosticHistoryEntity::class],
    version = 1,
    exportSchema = true,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun ipRuleDao(): IpRuleDao
    abstract fun appRuleDao(): AppRuleDao
    abstract fun diagnosticHistoryDao(): DiagnosticHistoryDao

    companion object {
        const val NAME = "localflow.db"

        /** No schema changes yet (version 1). */
        val MIGRATIONS: Array<Migration> = emptyArray()
    }
}
