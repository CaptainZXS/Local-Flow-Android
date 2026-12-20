package com.localflow.android.data

import androidx.room.testing.MigrationTestHelper
import androidx.test.platform.app.InstrumentationRegistry
import com.localflow.android.data.db.AppDatabase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Verifies the Room 1 → 2 migration that splits the legacy combined app policy into independent
 * network and VPN dimensions. Every legacy value must survive with the documented mapping.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class AppDatabaseMigrationTest {
    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        AppDatabase::class.java,
    )

    private fun insertLegacyRule(
        db: androidx.sqlite.db.SupportSQLiteDatabase,
        id: String,
        packageName: String,
        policy: String,
        enabled: Boolean = true,
    ) {
        db.execSQL(
            "INSERT INTO app_rules (id, name, packageName, policy, description, enabled, " +
                "baselineVersionCode, baselineVersionName, baselineLastUpdateTime, " +
                "createdAtEpochMs, updatedAtEpochMs) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
            arrayOf(
                id, "App $packageName", packageName, policy, "note-$policy",
                if (enabled) 1 else 0, 42L, "1.2", 900L, 1000L, 2000L,
            ),
        )
    }

    @Test
    fun migration1To2SplitsCombinedPoliciesWithoutLosingData() {
        helper.createDatabase(TEST_DB, 1).apply {
            insertLegacyRule(this, "1111111111111111", "com.example.through", "THROUGH_VPN")
            insertLegacyRule(this, "2222222222222222", "com.example.wifi", "WI_FI_ONLY", enabled = false)
            insertLegacyRule(this, "3333333333333333", "com.example.default", "DEFAULT")
            close()
        }

        val db = helper.runMigrationsAndValidate(TEST_DB, 2, true, AppDatabase.MIGRATION_1_2)
        db.query(
            "SELECT packageName, networkPolicy, vpnPolicy, description, enabled, " +
                "baselineVersionCode, baselineVersionName, baselineLastUpdateTime, " +
                "createdAtEpochMs, updatedAtEpochMs FROM app_rules ORDER BY packageName",
        ).use { cursor ->
            assertEquals(3, cursor.count)

            cursor.moveToNext()
            assertEquals("com.example.default", cursor.getString(0))
            assertEquals("SYSTEM_DEFAULT", cursor.getString(1))
            assertEquals("DEFAULT", cursor.getString(2))
            assertEquals("note-DEFAULT", cursor.getString(3))
            assertEquals(1, cursor.getInt(4))
            assertEquals(42L, cursor.getLong(5))
            assertEquals("1.2", cursor.getString(6))
            assertEquals(900L, cursor.getLong(7))
            assertEquals(1000L, cursor.getLong(8))
            assertEquals(2000L, cursor.getLong(9))

            cursor.moveToNext()
            assertEquals("com.example.through", cursor.getString(0))
            assertEquals("SYSTEM_DEFAULT", cursor.getString(1))
            assertEquals("THROUGH_VPN", cursor.getString(2))

            cursor.moveToNext()
            assertEquals("com.example.wifi", cursor.getString(0))
            assertEquals("WIFI_ONLY", cursor.getString(1))
            assertEquals("BYPASS_VPN", cursor.getString(2))
            assertEquals(0, cursor.getInt(4))
        }
        db.close()
    }

    @Test
    fun migrationKeepsAnEmptyTableEmpty() {
        helper.createDatabase(TEST_DB, 1).close()
        val db = helper.runMigrationsAndValidate(TEST_DB, 2, true, AppDatabase.MIGRATION_1_2)
        db.query("SELECT COUNT(*) FROM app_rules").use { cursor ->
            cursor.moveToNext()
            assertEquals(0, cursor.getInt(0))
        }
        db.query("SELECT name FROM sqlite_master WHERE type='index' AND name='index_app_rules_packageName'").use { cursor ->
            assertTrue(cursor.count >= 1)
            cursor.moveToNext()
            assertEquals("index_app_rules_packageName", cursor.getString(0))
        }
        db.close()
    }

    private companion object {
        const val TEST_DB = "migration-test.db"
    }
}
