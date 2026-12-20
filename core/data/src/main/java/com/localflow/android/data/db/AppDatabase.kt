package com.localflow.android.data.db

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * Room schema version 2. The app policy model moved from one combined policy column to two
 * independent dimensions (network + VPN). [MIGRATION_1_2] preserves every saved policy by
 * mapping the legacy value; it never drops user configuration. Future schema changes must add a
 * [Migration] to [MIGRATIONS] and be covered by a migration test; destructive fallback is
 * intentionally not enabled.
 */
@Database(
    entities = [IpRuleEntity::class, AppRuleEntity::class, DiagnosticHistoryEntity::class],
    version = 2,
    exportSchema = true,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun ipRuleDao(): IpRuleDao
    abstract fun appRuleDao(): AppRuleDao
    abstract fun diagnosticHistoryDao(): DiagnosticHistoryDao

    companion object {
        const val NAME = "localflow.db"

        /**
         * Splits the legacy combined app policy into independent dimensions:
         * - `THROUGH_VPN` → network `SYSTEM_DEFAULT`, VPN `THROUGH_VPN`
         * - `WI_FI_ONLY`  → network `WIFI_ONLY`, VPN `BYPASS_VPN` (the legacy label explicitly
         *   meant bypass; see LegacyAppPolicyMapping)
         * - anything else (`DEFAULT`, unknown) → network `SYSTEM_DEFAULT`, VPN `DEFAULT`
         *
         * SQLite's `ALTER TABLE ... DROP COLUMN` is not available on every supported Android
         * version, so the table is rebuilt and renamed, then the index is recreated.
         */
        val MIGRATION_1_2: Migration = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `app_rules_new` (" +
                        "`id` TEXT NOT NULL, " +
                        "`name` TEXT NOT NULL, " +
                        "`packageName` TEXT NOT NULL, " +
                        "`networkPolicy` TEXT NOT NULL, " +
                        "`vpnPolicy` TEXT NOT NULL, " +
                        "`description` TEXT NOT NULL, " +
                        "`enabled` INTEGER NOT NULL, " +
                        "`baselineVersionCode` INTEGER, " +
                        "`baselineVersionName` TEXT, " +
                        "`baselineLastUpdateTime` INTEGER, " +
                        "`createdAtEpochMs` INTEGER NOT NULL, " +
                        "`updatedAtEpochMs` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`id`))",
                )
                db.execSQL(
                    "INSERT INTO `app_rules_new` (" +
                        "`id`, `name`, `packageName`, `networkPolicy`, `vpnPolicy`, `description`, `enabled`, " +
                        "`baselineVersionCode`, `baselineVersionName`, `baselineLastUpdateTime`, " +
                        "`createdAtEpochMs`, `updatedAtEpochMs`) " +
                        "SELECT `id`, `name`, `packageName`, " +
                        "CASE `policy` " +
                        "WHEN 'WI_FI_ONLY' THEN 'WIFI_ONLY' " +
                        "ELSE 'SYSTEM_DEFAULT' END, " +
                        "CASE `policy` " +
                        "WHEN 'THROUGH_VPN' THEN 'THROUGH_VPN' " +
                        "WHEN 'WI_FI_ONLY' THEN 'BYPASS_VPN' " +
                        "ELSE 'DEFAULT' END, " +
                        "`description`, `enabled`, " +
                        "`baselineVersionCode`, `baselineVersionName`, `baselineLastUpdateTime`, " +
                        "`createdAtEpochMs`, `updatedAtEpochMs` " +
                        "FROM `app_rules`",
                )
                db.execSQL("DROP TABLE `app_rules`")
                db.execSQL("ALTER TABLE `app_rules_new` RENAME TO `app_rules`")
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_app_rules_packageName` ON `app_rules` (`packageName`)")
            }
        }

        val MIGRATIONS: Array<Migration> = arrayOf(MIGRATION_1_2)
    }
}
