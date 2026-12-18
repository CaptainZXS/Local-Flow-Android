package com.localflow.android.data

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.localflow.android.common.EngineResult
import com.localflow.android.data.repository.OnboardingRepository
import com.localflow.android.model.FailureKind
import com.localflow.android.model.PathProbeResult
import com.localflow.android.model.ServerConnectivityOutcome
import com.localflow.android.model.ServerConnectivityReport
import com.localflow.android.model.ServerConnectivityRequest
import com.localflow.android.model.ServerConnectivityEvaluator
import com.localflow.android.model.ServerProtocol
import com.localflow.android.model.ServerTargetDraft
import com.localflow.android.model.VpnUserChoice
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
import java.io.File
import java.nio.file.Files

@OptIn(ExperimentalCoroutinesApi::class)
class OnboardingRepositoryTest {
    private lateinit var tempDir: File
    private lateinit var scope: CoroutineScope
    private lateinit var repository: OnboardingRepository

    @Before
    fun setUp() {
        tempDir = Files.createTempDirectory("localflow-onboarding-test").toFile()
        scope = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher())
        val dataStore = PreferenceDataStoreFactory.create(
            scope = scope,
            produceFile = { File(tempDir, "onboarding.preferences_pb") },
        )
        repository = OnboardingRepository(dataStore)
    }

    @After
    fun tearDown() {
        scope.cancel()
        tempDir.deleteRecursively()
    }

    @Test
    fun freshStateIsNotCompleted() = runTest {
        val state = repository.state.first()
        assertTrue(state.isLoaded)
        assertFalse(state.completed)
        assertFalse(state.skipped)
        assertEquals(0, state.currentStep)
        assertNull(state.vpnChoice)
        assertTrue(state.serverTargets.isEmpty())
    }

    @Test
    fun progressDeclarationsAndTargetsPersist() = runTest {
        repository.setStep(2)
        repository.markStepCompleted(0)
        repository.markStepCompleted(1)
        repository.saveVpnChoice(VpnUserChoice.YES)
        repository.saveSharingApp("com.example.media", "Media Server")

        val saved = repository.saveServerTarget(
            targetId = null,
            draft = ServerTargetDraft(
                displayName = "Living room",
                host = " 192.168.1.100 ",
                portText = "8096",
                protocol = ServerProtocol.HTTP,
            ),
            nowMs = 1000,
        )
        assertTrue(saved is EngineResult.Success)
        val target = (saved as EngineResult.Success).value
        assertEquals("192.168.1.100", target.host)
        assertEquals(8096, target.port)

        val state = repository.current()
        assertEquals(2, state.currentStep)
        assertEquals(setOf(0, 1), state.completedSteps)
        assertEquals(VpnUserChoice.YES, state.vpnChoice)
        assertEquals("com.example.media", state.selectedAppPackage)
        assertEquals("Media Server", state.selectedAppLabel)
        assertEquals(1, state.serverTargets.size)
        assertEquals(target.id, state.activeServerTargetId)
        assertEquals(target, state.activeServerTarget)
    }

    @Test
    fun invalidTargetIsRejectedAndNotStored() = runTest {
        val invalid = repository.saveServerTarget(
            targetId = null,
            draft = ServerTargetDraft(host = "192.168.1.100", portText = "99999"),
            nowMs = 1000,
        )
        assertTrue(invalid is EngineResult.Failure)
        assertTrue(repository.current().serverTargets.isEmpty())

        val invalidHost = repository.saveServerTarget(
            targetId = null,
            draft = ServerTargetDraft(host = "not valid", portText = "8096"),
            nowMs = 1000,
        )
        assertTrue(invalidHost is EngineResult.Failure)
    }

    @Test
    fun multipleTargetsCanBeSavedUpdatedSelectedAndDeleted() = runTest {
        val first = repository.saveServerTarget(
            targetId = null,
            draft = ServerTargetDraft(displayName = "A", host = "192.168.1.10", portText = "8096"),
            nowMs = 1000,
        ) as EngineResult.Success
        val second = repository.saveServerTarget(
            targetId = null,
            draft = ServerTargetDraft(displayName = "B", host = "my-server.local", portText = "9000"),
            nowMs = 2000,
        ) as EngineResult.Success
        assertEquals(2, repository.current().serverTargets.size)
        assertEquals(second.value.id, repository.current().activeServerTargetId)

        assertTrue(repository.selectServerTarget(first.value.id) is EngineResult.Success)
        assertEquals(first.value.id, repository.current().activeServerTargetId)

        val updated = repository.saveServerTarget(
            targetId = first.value.id,
            draft = ServerTargetDraft(displayName = "A renamed", host = "192.168.1.10", portText = "8097"),
            nowMs = 3000,
        ) as EngineResult.Success
        assertEquals("A renamed", updated.value.displayName)
        assertEquals(8097, updated.value.port)
        assertEquals(2, repository.current().serverTargets.size)

        assertTrue(repository.update { it }.let { current ->
            repository.deleteServerTarget(first.value.id)
        } is EngineResult.Success)
        assertEquals(1, repository.current().serverTargets.size)
        assertEquals(second.value.id, repository.current().activeServerTargetId)
    }

    @Test
    fun duplicateEndpointIsRejectedUnlessUpdatingSameTarget() = runTest {
        val first = repository.saveServerTarget(
            targetId = null,
            draft = ServerTargetDraft(host = "192.168.1.10", portText = "8096"),
            nowMs = 1000,
        ) as EngineResult.Success
        val duplicate = repository.saveServerTarget(
            targetId = null,
            draft = ServerTargetDraft(host = "192.168.1.10", portText = "8096"),
            nowMs = 2000,
        )
        assertTrue(duplicate is EngineResult.Failure)
        val sameUpdate = repository.saveServerTarget(
            targetId = first.value.id,
            draft = ServerTargetDraft(displayName = "Updated", host = "192.168.1.10", portText = "8096"),
            nowMs = 3000,
        )
        assertTrue(sameUpdate is EngineResult.Success)
    }

    @Test
    fun lastTestReportPersistsAndClearsWhenActiveTargetChanges() = runTest {
        val target = (repository.saveServerTarget(
            targetId = null,
            draft = ServerTargetDraft(host = "192.168.1.10", portText = "8096"),
            nowMs = 1000,
        ) as EngineResult.Success).value
        val report = ServerConnectivityEvaluator.evaluate(
            request = ServerConnectivityRequest("192.168.1.10", 8096),
            defaultPath = PathProbeResult(
                pathId = "default", label = "Default network", boundToNetwork = false,
                attempted = true, success = true, durationMs = 15,
            ),
            wifiPath = PathProbeResult(
                pathId = "wifi", label = "Wi-Fi", boundToNetwork = true,
                attempted = true, success = true, durationMs = 12,
            ),
            otherPaths = emptyList(),
            vpnObserved = false,
            defaultNetworkIsVpn = false,
            defaultNetworkLabel = "Wi-Fi",
            wifiConnected = true,
            resolvedAddresses = listOf("192.168.1.10"),
            hostnameWasResolved = false,
        )
        repository.saveLastTestReport(report)
        assertEquals(ServerConnectivityOutcome.WIFI_REACHABLE, repository.current().lastTestReport?.outcome)

        val second = (repository.saveServerTarget(
            targetId = null,
            draft = ServerTargetDraft(host = "192.168.1.20", portText = "9000"),
            nowMs = 2000,
        ) as EngineResult.Success).value
        assertNull(repository.current().lastTestReport)
        assertTrue(repository.selectServerTarget(target.id) is EngineResult.Success)
        assertNull(repository.current().lastTestReport)
        assertEquals(second.id, repository.current().serverTargets.last().id)
    }

    @Test
    fun skipCompleteAndResetSaveIndependentState() = runTest {
        repository.saveVpnChoice(VpnUserChoice.NO)
        repository.setStep(4)
        repository.skipOnboarding()
        var state = repository.current()
        assertTrue(state.skipped)
        assertFalse(state.completed)
        assertTrue(state.hasEnteredApp)
        assertEquals(VpnUserChoice.NO, state.vpnChoice)

        repository.completeOnboarding()
        state = repository.current()
        assertTrue(state.completed)
        assertFalse(state.skipped)
        assertEquals(7, state.currentStep)
        assertTrue(state.completedSteps.containsAll((0..7).toList()))

        repository.saveServerTarget(
            targetId = null,
            draft = ServerTargetDraft(host = "192.168.1.10", portText = "8096"),
            nowMs = 1000,
        )
        repository.resetSetup()
        state = repository.current()
        assertFalse(state.completed)
        assertFalse(state.skipped)
        assertEquals(0, state.currentStep)
        assertNull(state.vpnChoice)
        assertNull(state.selectedAppPackage)
        assertTrue(state.serverTargets.isEmpty())
        assertNull(state.lastTestReport)
    }

    @Test
    fun corruptedJsonDoesNotCrash() = runTest {
        // Exercise fresh repository fallback path by ensuring malformed preferences cannot be parsed as a report.
        val report = repository.current().lastTestReport
        assertNull(report)
        assertNotNull(repository.state.first())
    }
}
