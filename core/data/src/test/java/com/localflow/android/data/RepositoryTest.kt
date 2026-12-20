package com.localflow.android.data

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.localflow.android.common.EngineResult
import com.localflow.android.common.LocalFlowError
import com.localflow.android.data.db.AppDatabase
import com.localflow.android.data.repository.AppRuleRepository
import com.localflow.android.data.repository.DiagnosticHistoryRepository
import com.localflow.android.data.repository.IpRuleRepository
import com.localflow.android.data.repository.SettingsRepository
import com.localflow.android.model.NetworkPolicy
import com.localflow.android.model.DiagnosticOutcome
import com.localflow.android.model.DiagnosticPathKind
import com.localflow.android.model.DiagnosticReport
import com.localflow.android.model.InstalledApp
import com.localflow.android.model.IpPolicy
import com.localflow.android.model.IpRuleDraft
import com.localflow.android.model.OperatingMode
import com.localflow.android.model.TcpProbeResult
import com.localflow.android.model.VpnPolicy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.Config
import java.io.File
import java.util.UUID

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
@ConscryptMode(ConscryptMode.Mode.OFF)
class RepositoryTest {
    private lateinit var context: Context
    private lateinit var db: AppDatabase
    private lateinit var ipRepo: IpRuleRepository
    private lateinit var appRepo: AppRuleRepository
    private lateinit var historyRepo: DiagnosticHistoryRepository

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val dispatcher = UnconfinedTestDispatcher()
        ipRepo = IpRuleRepository(db.ipRuleDao(), db, dispatcher)
        appRepo = AppRuleRepository(db.appRuleDao(), db, dispatcher)
        historyRepo = DiagnosticHistoryRepository(db.diagnosticHistoryDao(), dispatcher)
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun ipRuleCrudAndValidation() = runTest {
        assertTrue(ipRepo.getAll().isEmpty())

        val added = ipRepo.add(IpRuleDraft(name = "  Media  ", ip = " 192.168.0.104 ", port = 8096, policy = IpPolicy.BYPASS_VPN, description = "LAN"), nowMs = 100)
        assertTrue(added is EngineResult.Success)
        val rule = (added as EngineResult.Success).value
        assertEquals("Media", rule.name)
        assertEquals("192.168.0.104", rule.ip)
        assertEquals(8096, rule.port)
        assertEquals(16, rule.id.length)
        assertTrue(rule.enabled)

        val duplicate = ipRepo.add(IpRuleDraft(ip = "192.168.0.104"), nowMs = 200)
        assertTrue(duplicate is EngineResult.Failure)
        assertTrue((duplicate as EngineResult.Failure).error is LocalFlowError.Conflict)

        val invalidIp = ipRepo.add(IpRuleDraft(ip = "192.168.0.0/24"), nowMs = 200)
        assertTrue(invalidIp is EngineResult.Failure)
        assertTrue((invalidIp as EngineResult.Failure).error is LocalFlowError.Validation)

        val invalidPort = ipRepo.add(IpRuleDraft(ip = "10.0.0.1", port = 70000), nowMs = 200)
        assertTrue(invalidPort is EngineResult.Failure)
        assertTrue((invalidPort as EngineResult.Failure).error.userMessage.contains("Port must be"))

        val nameFallback = ipRepo.add(IpRuleDraft(name = " ", ip = "10.0.0.2"), nowMs = 200)
        assertEquals("10.0.0.2", ((nameFallback as EngineResult.Success).value).name)

        val updated = ipRepo.update(rule.id, IpRuleDraft(name = "Media v2", ip = "192.168.0.105", port = null, policy = IpPolicy.THROUGH_VPN, description = "moved"), nowMs = 300)
        assertTrue(updated is EngineResult.Success)
        val updatedRule = (updated as EngineResult.Success).value
        assertEquals(rule.id, updatedRule.id)
        assertEquals(100, updatedRule.createdAtEpochMs)
        assertEquals(300, updatedRule.updatedAtEpochMs)
        assertEquals(IpPolicy.THROUGH_VPN, updatedRule.policy)
        assertNull(updatedRule.port)
        assertTrue(updatedRule.enabled)

        val duplicateUpdate = ipRepo.update(updatedRule.id, IpRuleDraft(ip = "10.0.0.2"), nowMs = 350)
        assertTrue(duplicateUpdate is EngineResult.Failure)

        assertTrue(ipRepo.setEnabled(rule.id, false, nowMs = 400) is EngineResult.Success)
        assertFalse(ipRepo.getById(rule.id)!!.enabled)
        assertTrue(ipRepo.setEnabled(rule.id, true, nowMs = 450) is EngineResult.Success)

        assertEquals(2, ipRepo.rules.first().size)
        assertTrue(ipRepo.delete(rule.id) is EngineResult.Success)
        assertNull(ipRepo.getById(rule.id))
        assertTrue(ipRepo.delete("does-not-exist") is EngineResult.Failure)
    }

    @Test
    fun repositoryReplaceAllIsAtomicAndDuplicateSafe() = runTest {
        val first = (ipRepo.add(IpRuleDraft(ip = "192.168.0.10"), nowMs = 1) as EngineResult.Success).value
        val second = first.copy(id = "2222222222222222", ip = "192.168.0.11")
        assertTrue(ipRepo.replaceAll(listOf(first, second)) is EngineResult.Success)
        assertEquals(2, ipRepo.getAll().size)

        val conflict = first.copy(id = "3333333333333333")
        val result = ipRepo.replaceAll(listOf(first, conflict))
        assertTrue(result is EngineResult.Failure)
        assertEquals("Existing rules remain when replacement fails", 2, ipRepo.getAll().size)
    }

    @Test
    fun appRuleCrudBaselineAndApproval() = runTest {
        val installed = InstalledApp("com.example.app", "Example", "1.0", 10, 500, isSystemApp = false)
        val added = appRepo.add("com.example.app", null, NetworkPolicy.WIFI_ONLY, VpnPolicy.BYPASS_VPN, "desc", installed, nowMs = 100)
        assertTrue(added is EngineResult.Success)
        val rule = (added as EngineResult.Success).value
        assertEquals("Example", rule.name)
        assertEquals(NetworkPolicy.WIFI_ONLY, rule.networkPolicy)
        assertEquals(VpnPolicy.BYPASS_VPN, rule.vpnPolicy)
        assertEquals(10L, rule.baseline?.versionCode)

        val duplicate = appRepo.add("com.example.app", null, NetworkPolicy.SYSTEM_DEFAULT, VpnPolicy.DEFAULT, "", installed, 200)
        assertTrue(duplicate is EngineResult.Failure && (duplicate as EngineResult.Failure).error is LocalFlowError.Conflict)

        val invalidPkg = appRepo.add("Not A Package", null, NetworkPolicy.SYSTEM_DEFAULT, VpnPolicy.DEFAULT, "", installed.copy(packageName = "Not A Package"), 200)
        assertTrue(invalidPkg is EngineResult.Failure && (invalidPkg as EngineResult.Failure).error is LocalFlowError.Validation)

        val wrongInstalled = appRepo.add("com.other.app", null, NetworkPolicy.SYSTEM_DEFAULT, VpnPolicy.DEFAULT, "", installed, 200)
        assertTrue(wrongInstalled is EngineResult.Failure)

        val updated = appRepo.update(rule.id, "Renamed", NetworkPolicy.SYSTEM_DEFAULT, VpnPolicy.THROUGH_VPN, "updated", nowMs = 300)
        assertTrue(updated is EngineResult.Success)
        val updatedRule = (updated as EngineResult.Success).value
        assertEquals("Renamed", updatedRule.name)
        assertEquals(NetworkPolicy.SYSTEM_DEFAULT, updatedRule.networkPolicy)
        assertEquals(VpnPolicy.THROUGH_VPN, updatedRule.vpnPolicy)
        assertEquals(rule.packageName, updatedRule.packageName)
        assertEquals(rule.baseline, updatedRule.baseline)

        val newer = installed.copy(versionCode = 11, versionName = "1.1", lastUpdateTime = 600)
        val approved = appRepo.approveBaseline(rule.id, newer, nowMs = 400)
        assertTrue(approved is EngineResult.Success)
        assertEquals(11L, (approved as EngineResult.Success).value.baseline?.versionCode)

        assertTrue(appRepo.setEnabled(rule.id, false, 500) is EngineResult.Success)
        assertFalse(appRepo.getById(rule.id)!!.enabled)

        assertEquals(1, appRepo.rules.first().size)
        assertTrue(appRepo.delete(rule.id) is EngineResult.Success)
        assertTrue(appRepo.getAll().isEmpty())
    }

    @Test
    fun appRuleLimitIs256() = runTest {
        repeat(256) { index ->
            val pkg = "com.example.app$index"
            val result = appRepo.add(pkg, "App $index", NetworkPolicy.SYSTEM_DEFAULT, VpnPolicy.DEFAULT, "", InstalledApp(pkg, "App $index", "1", 1, 1), index.toLong())
            assertTrue(result is EngineResult.Success)
        }
        val over = appRepo.add("com.example.over", "Over", NetworkPolicy.SYSTEM_DEFAULT, VpnPolicy.DEFAULT, "", InstalledApp("com.example.over", "Over", "1", 1, 1), 999)
        assertTrue(over is EngineResult.Failure)
        assertTrue((over as EngineResult.Failure).error.userMessage.contains("256"))
    }

    @Test
    fun diagnosticHistoryRetentionAndRoundTrip() = runTest {
        repeat(60) { index ->
            val report = DiagnosticReport(
                id = "report-$index",
                checkedAtEpochMs = 1000L + index,
                destination = "192.168.0.104",
                port = 8096,
                pathKind = DiagnosticPathKind.NETWORK_BOUND,
                selectedNetworkLabel = "Wi-Fi · wlan0",
                tcp = TcpProbeResult("192.168.0.104", 8096, success = true, durationMs = 12, localAddress = "192.168.0.2:50000"),
                reachable = true,
                outcome = DiagnosticOutcome.CONNECTIVITY_VERIFIED,
                failureLayer = com.localflow.android.model.FailureLayer.NONE,
                diagnosis = "ok",
                warnings = listOf("A third-party VPN is active. LocalFlow cannot verify or change its routes."),
            )
            assertTrue(historyRepo.add(report) is EngineResult.Success)
        }
        val recent = historyRepo.recent()
        assertEquals(50, recent.size)
        assertEquals("report-59", recent.first().id)
        assertEquals("report-10", recent.last().id)
        val latest = historyRepo.latest()!!
        assertEquals(DiagnosticOutcome.CONNECTIVITY_VERIFIED, latest.outcome)
        assertEquals(8096, latest.tcp?.port)
        assertTrue(latest.warnings.isNotEmpty())
        assertEquals(50, historyRepo.history.first().size)

        assertTrue(historyRepo.clear() is EngineResult.Success)
        assertTrue(historyRepo.recent().isEmpty())
    }

    @Test
    fun settingsDataStorePersistsAndNormalizes() = runTest {
        val file = File(context.filesDir, "test-${UUID.randomUUID()}.preferences_pb")
        val scope = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher(testScheduler))
        val dataStore = PreferenceDataStoreFactory.create(scope = scope, produceFile = { file })
        try {
            val repo = SettingsRepository(dataStore)
            assertEquals(OperatingMode.MONITOR, repo.current().operatingMode)
            assertEquals("info", repo.current().logLevel)

            val updated = repo.update {
                it.copy(
                    logLevel = "debug",
                    foregroundPollSeconds = 50,
                    diagnosticTimeoutMs = 4000,
                    notifyOnFailure = false,
                    backgroundCheckMinutes = 60,
                )
            }
            assertEquals("debug", updated.logLevel)
            assertEquals(50, updated.foregroundPollSeconds)
            assertEquals(4000, updated.diagnosticTimeoutMs)
            assertFalse(updated.notifyOnFailure)

            repo.setLastNotifiedFingerprint("ip:1")
            assertEquals("ip:1", repo.getLastNotifiedFingerprint())

            // A fresh repository over the same DataStore restores the same persisted values.
            val reopened = SettingsRepository(dataStore)
            val restored = reopened.current()
            assertEquals("debug", restored.logLevel)
            assertEquals(50, restored.foregroundPollSeconds)
            assertEquals(60, restored.backgroundCheckMinutes)
            assertEquals(OperatingMode.MONITOR, restored.operatingMode)
            assertEquals("ip:1", reopened.getLastNotifiedFingerprint())

            val clamped = repo.update { it.copy(foregroundPollSeconds = 1, logLevel = "bogus") }
            assertEquals(5, clamped.foregroundPollSeconds)
            assertEquals("info", clamped.logLevel)
        } finally {
            scope.cancel()
            file.delete()
        }
    }
}
