package com.localflow.android.model

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StatusClassifierTest {
    private val baseRule = IpRule(
        id = "0123456789abcdef",
        name = "MediaServer",
        ip = "192.168.0.104",
        port = 8096,
        policy = IpPolicy.BYPASS_VPN,
        description = "",
        enabled = true,
        createdAtEpochMs = 1000,
        updatedAtEpochMs = 1000,
    )

    @Test
    fun monitorIpRuleStatusesNeverClaimEnforcement() {
        val configured = StatusClassifier.classifyIpRule(baseRule, OperatingMode.MONITOR)
        assertEquals(RuleStatus.CONFIGURED, configured.status)
        assertEquals("Not enforced · Monitor Mode", configured.enforcementLabel)
        assertTrue(configured.detail.contains("monitoring target"))
        assertFalse(configured.status == RuleStatus.ROUTE_APPLIED || configured.status == RuleStatus.CONNECTIVITY_VERIFIED)

        val planned = StatusClassifier.classifyIpRule(
            baseRule.copy(policy = IpPolicy.THROUGH_VPN), OperatingMode.MONITOR,
        )
        assertEquals(RuleStatus.PLANNED, planned.status)
        assertTrue(planned.detail.contains("reserved policy"))

        val disabled = StatusClassifier.classifyIpRule(baseRule.copy(enabled = false), OperatingMode.MONITOR)
        assertEquals(RuleStatus.DISABLED, disabled.status)

        val invalid = StatusClassifier.classifyIpRule(baseRule.copy(ip = "not-an-ip"), OperatingMode.MONITOR)
        assertEquals(RuleStatus.BLOCKED_OR_FAILED, invalid.status)
    }

    @Test
    fun vpnModeIsNeverClaimedInThisBuild() {
        val configured = StatusClassifier.classifyIpRule(baseRule, OperatingMode.LOCALFLOW_VPN)
        assertEquals(RuleStatus.CONFIGURED, configured.status)
        assertTrue(configured.detail.contains("not available in this build"))
        val app = AppRule(
            id = "aaaaaaaaaaaaaaaa", name = "Chrome", packageName = "com.android.chrome",
            policy = AppPolicy.THROUGH_VPN, createdAtEpochMs = 1, updatedAtEpochMs = 1,
            baseline = PackageBaseline(10, "130", 1),
        )
        val installed = InstalledApp("com.android.chrome", "Chrome", "130", 10, 1)
        val inspection = BaselineInspector.inspect(app, installed)
        val evaluation = StatusClassifier.classifyAppRule(app, OperatingMode.LOCALFLOW_VPN, inspection)
        assertEquals(RuleStatus.CONFIGURED, evaluation.status)
        assertTrue(evaluation.detail.contains("not available in this build"))
    }

    @Test
    fun diagnosticEvidenceDoesNotPromoteRuleStatusInMonitorMode() {
        val report = successfulReport()
        val evaluation = StatusClassifier.classifyIpRule(baseRule, OperatingMode.MONITOR, report)
        assertEquals(RuleStatus.CONFIGURED, evaluation.status)
        assertEquals(report.checkedAtEpochMs, evaluation.lastVerifiedEpochMs)
        assertTrue(evaluation.lastDiagnosticSummary!!.contains("CONNECTIVITY_VERIFIED"))
    }

    @Test
    fun appRuleClassificationMonitor() {
        val rule = AppRule(
            id = "aaaaaaaaaaaaaaaa", name = "Chrome", packageName = "com.android.chrome",
            policy = AppPolicy.WI_FI_ONLY, createdAtEpochMs = 1, updatedAtEpochMs = 1,
            baseline = PackageBaseline(100, "1.0", 500),
        )
        val installed = InstalledApp("com.android.chrome", "Chrome", "1.0", 100, 500)

        val ok = StatusClassifier.classifyAppRule(rule, OperatingMode.MONITOR, BaselineInspector.inspect(rule, installed))
        assertEquals(RuleStatus.CONFIGURED, ok.status)
        assertEquals("Not enforced · Monitor Mode", ok.enforcementLabel)
        assertTrue(ok.detail.contains("configured but not enforced"))

        val changed = StatusClassifier.classifyAppRule(
            rule, OperatingMode.MONITOR,
            BaselineInspector.inspect(rule, installed.copy(versionCode = 101, versionName = "1.1")),
        )
        assertEquals(RuleStatus.CONFIGURED, changed.status)
        assertEquals(PackageState.CHANGED, changed.packageState)
        assertTrue(changed.detail.contains("Review and approve"))

        val missing = StatusClassifier.classifyAppRule(rule, OperatingMode.MONITOR, BaselineInspector.inspect(rule, null))
        assertEquals(RuleStatus.BLOCKED_OR_FAILED, missing.status)
        assertEquals(PackageState.MISSING, missing.packageState)

        val disabled = StatusClassifier.classifyAppRule(
            rule.copy(enabled = false), OperatingMode.MONITOR,
            BaselineInspector.inspect(rule, installed),
        )
        assertEquals(RuleStatus.DISABLED, disabled.status)
    }

    @Test
    fun summariesCountTruthfully() {
        val active = IpRuleView(baseRule, StatusClassifier.classifyIpRule(baseRule, OperatingMode.MONITOR))
        val planned = IpRuleView(
            baseRule.copy(id = "1111111111111111", ip = "10.0.0.2", policy = IpPolicy.THROUGH_VPN),
            StatusClassifier.classifyIpRule(baseRule.copy(ip = "10.0.0.2", policy = IpPolicy.THROUGH_VPN), OperatingMode.MONITOR),
        )
        val disabled = IpRuleView(
            baseRule.copy(id = "2222222222222222", ip = "10.0.0.3", enabled = false),
            StatusClassifier.classifyIpRule(baseRule.copy(ip = "10.0.0.3", enabled = false), OperatingMode.MONITOR),
        )
        val summary = StatusClassifier.summarizeIp(listOf(active, planned, disabled))
        assertEquals(3, summary.total)
        assertEquals(1, summary.configured)
        assertEquals(1, summary.planned)
        assertEquals(1, summary.disabled)
        assertEquals(0, summary.failing)
        assertEquals(0, summary.working)

        val appRule = AppRule(
            id = "aaaaaaaaaaaaaaaa", name = "Chrome", packageName = "com.android.chrome",
            policy = AppPolicy.WI_FI_ONLY, createdAtEpochMs = 1, updatedAtEpochMs = 1,
            baseline = PackageBaseline(100, "1.0", 500),
        )
        val installed = InstalledApp("com.android.chrome", "Chrome", "1.0", 100, 500)
        val appView = AppRuleView(
            appRule,
            StatusClassifier.classifyAppRule(appRule, OperatingMode.MONITOR, BaselineInspector.inspect(appRule, installed)),
            installed,
        )
        val appSummary = StatusClassifier.summarizeApps(listOf(appView))
        assertEquals(1, appSummary.total)
        assertEquals(1, appSummary.wifiOnly)
        assertEquals(0, appSummary.failures)
    }

    @Test
    fun failureFingerprintAndAlertDedupe() {
        val failingRule = baseRule.copy(ip = "bad")
        val view = EngineView(
            ipRuleViews = listOf(
                IpRuleView(failingRule, StatusClassifier.classifyIpRule(failingRule, OperatingMode.MONITOR)),
            ),
        )
        val fingerprint = FailureFingerprint.compute(view)
        assertTrue(fingerprint.startsWith("ip:"))
        assertTrue(AlertDecider.shouldNotify(null, fingerprint, true))
        assertFalse(AlertDecider.shouldNotify(fingerprint, fingerprint, true))
        assertFalse(AlertDecider.shouldNotify(null, fingerprint, false))
        assertFalse(AlertDecider.shouldNotify(fingerprint, "", true))
    }

    private fun successfulReport(): DiagnosticReport = DiagnosticReport(
        id = "r1",
        checkedAtEpochMs = 1234,
        destination = "192.168.0.104",
        port = 8096,
        pathKind = DiagnosticPathKind.NETWORK_BOUND,
        reachable = true,
        outcome = DiagnosticOutcome.CONNECTIVITY_VERIFIED,
        tcp = TcpProbeResult("192.168.0.104", 8096, success = true, durationMs = 12, localAddress = "192.168.0.2:50000"),
        matchingRuleId = baseRule.id,
    )
}

class SerializationTest {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    @Test
    fun policyWireValuesMatchProductTerminology() {
        val policies = AppPolicy.entries.map { it.name to it.displayName }.toMap()
        assertEquals("THROUGH VPN", policies["THROUGH_VPN"])
        assertEquals("WI-FI ONLY (BYPASS VPN)", policies["WI_FI_ONLY"])
        assertEquals("DEFAULT", policies["DEFAULT"])
        assertEquals("BYPASS_VPN", IpPolicy.BYPASS_VPN.name)
        assertEquals("THROUGH_VPN", IpPolicy.THROUGH_VPN.name)
        assertEquals("BYPASS VPN", IpPolicy.BYPASS_VPN.badge)
        assertEquals("THROUGH VPN · PLANNED", IpPolicy.THROUGH_VPN.badge)

        assertEquals("\"THROUGH_VPN\"", json.encodeToString(AppPolicy.THROUGH_VPN))
        assertEquals("\"WI-FI_ONLY\"", json.encodeToString(AppPolicy.WI_FI_ONLY))
        assertEquals("\"DEFAULT\"", json.encodeToString(AppPolicy.DEFAULT))
        assertEquals(AppPolicy.WI_FI_ONLY, json.decodeFromString<AppPolicy>("\"WI-FI_ONLY\""))
        assertEquals(IpPolicy.BYPASS_VPN, json.decodeFromString<IpPolicy>("\"BYPASS_VPN\""))
    }

    @Test
    fun statusVocabularyIsStable() {
        assertEquals(
            listOf(
                "DISABLED", "CONFIGURED", "ROUTE_APPLIED", "ROUTE_VERIFIED",
                "CONNECTIVITY_VERIFIED", "BLOCKED_OR_FAILED", "PLANNED",
            ),
            RuleStatus.entries.map { it.wire },
        )
        RuleStatus.entries.forEach { assertEquals(it, RuleStatus.fromWire(it.wire)) }
        assertNull(RuleStatus.fromWire("ACTIVE"))
    }
}

class DiagnosticsTest {
    private val request = DiagnosticRequest(
        destination = "192.168.0.104",
        port = 8096,
        selectedNetworkKey = "n1",
        selectedNetworkLabel = "Wi-Fi · wlan0",
        timeoutMs = 1500,
    )

    @Test
    fun socketFailureClassification() {
        fun c(type: String, message: String?, phase: TcpPhase = TcpPhase.CONNECT, bound: Boolean = true) =
            SocketFailureClassifier.classify(SocketFailureSignal(type, message, phase, bound))

        assertEquals(FailureKind.TIMEOUT, c("SocketTimeoutException", "connect timed out"))
        assertEquals(FailureKind.TIMEOUT, c("IOException", "Timeout"))
        assertEquals(FailureKind.REFUSED, c("ConnectException", "Connection refused"))
        assertEquals(FailureKind.REFUSED, c("SocketException", "ECONNREFUSED"))
        assertEquals(FailureKind.UNREACHABLE, c("NoRouteToHostException", "No route to host"))
        assertEquals(FailureKind.UNREACHABLE, c("SocketException", "Network is unreachable"))
        assertEquals(FailureKind.NETWORK_DOWN, c("SocketException", "Network is down"))
        assertEquals(FailureKind.PERMISSION_DENIED, c("SecurityException", "Permission denied"))
        assertEquals(FailureKind.PERMISSION_DENIED, c("IOException", "EACCES", TcpPhase.CONNECT))
        assertEquals(FailureKind.PERMISSION_DENIED, c("IOException", "Operation not permitted", TcpPhase.CONNECT))
        assertEquals(FailureKind.BIND_FAILED, c("IOException", "bind failed", TcpPhase.BIND))
        assertEquals(FailureKind.DNS_FAILURE, c("UnknownHostException", "unknown host"))
        assertEquals(FailureKind.RESET, c("SocketException", "Connection reset"))
        assertEquals(FailureKind.OTHER, c("IOException", "something else"))
    }

    @Test
    fun successIsVerifiedOnlyForTcpPort() {
        val tcp = TcpProbeResult(
            "192.168.0.104", 8096, success = true, durationMs = 42,
            localAddress = "192.168.0.2:50000", boundToSelectedNetwork = true,
        )
        val result = DiagnosticsEvaluator.evaluate(request, tcp = tcp, vpnTransportObserved = true,
            vpnOwner = VpnOwnerCategory.THIRD_PARTY_OR_UNKNOWN)
        assertTrue(result.reachable)
        assertEquals(DiagnosticOutcome.CONNECTIVITY_VERIFIED, result.outcome)
        assertEquals(FailureLayer.NONE, result.failureLayer)
        assertTrue(result.diagnosis.contains("42 ms"))
        assertTrue(result.warnings.any { it.contains("third-party VPN") })
    }

    @Test
    fun noPortNeverVerifiedEvenWithUdpSend() {
        val noPort = request.copy(port = null)
        val udp = UdpSendObservation("192.168.0.104", 8096, 10, accepted = true)
        val result = DiagnosticsEvaluator.evaluate(noPort, udp = udp)
        assertFalse(result.reachable)
        assertEquals(DiagnosticOutcome.CONFIGURED, result.outcome)
        assertNull(result.failureKind)
        assertTrue(result.diagnosis.contains("No TCP test port"))
        assertTrue(result.diagnosis.contains("delivery not proven"))
    }

    @Test
    fun timeoutIsDestinationFailureAndDoesNotRunControl() {
        val tcp = TcpProbeResult(
            "192.168.0.104", 8096, success = false, errorKind = FailureKind.TIMEOUT,
            errorMessage = "connect timed out", durationMs = 1500, phase = TcpPhase.CONNECT,
        )
        val result = DiagnosticsEvaluator.evaluate(request, tcp = tcp)
        assertEquals(DiagnosticOutcome.BLOCKED_OR_FAILED, result.outcome)
        assertEquals(FailureLayer.DESTINATION, result.failureLayer)
        assertEquals(FailureKind.TIMEOUT, result.failureKind)
        assertFalse(result.reachable)
    }

    @Test
    fun boundPermissionFailureWithSuccessfulControlIsLocalFilter() {
        val tcp = TcpProbeResult(
            "192.168.0.104", 8096, success = false, errorKind = FailureKind.BIND_FAILED,
            errorMessage = "bind failed", phase = TcpPhase.BIND,
        )
        val control = TcpProbeResult(
            "192.168.0.104", 8096, success = true, boundToSelectedNetwork = false,
            durationMs = 30, localAddress = "10.0.0.5:40000",
        )
        val result = DiagnosticsEvaluator.evaluate(
            request, tcp = tcp, control = control, defaultNetworkIsVpn = true,
            vpnTransportObserved = true, vpnOwner = VpnOwnerCategory.THIRD_PARTY_OR_UNKNOWN,
        )
        assertFalse(result.reachable)
        assertEquals(DiagnosticOutcome.BLOCKED_OR_FAILED, result.outcome)
        assertEquals(FailureLayer.LOCAL_FILTER, result.failureLayer)
        assertEquals(FailureKind.BIND_FAILED, result.failureKind)
        assertTrue(result.diagnosis.contains("system default control succeeded"))
        assertTrue(result.warnings.any { it.contains("VPN lockdown") })
    }

    @Test
    fun preflightNetworkUnavailableIsProbeBind() {
        val result = DiagnosticsEvaluator.evaluate(
            request,
            preflightFailure = DiagnosticPreflightFailure(FailureKind.NETWORK_UNAVAILABLE, "The selected network is no longer available."),
        )
        assertEquals(DiagnosticOutcome.BLOCKED_OR_FAILED, result.outcome)
        assertEquals(FailureLayer.PROBE_BIND, result.failureLayer)
        assertEquals(FailureKind.NETWORK_UNAVAILABLE, result.failureKind)
    }

    @Test
    fun systemDefaultPathDoesNotClaimBinding() {
        val default = request.copy(selectedNetworkKey = null, selectedNetworkLabel = "System default")
        assertEquals(DiagnosticPathKind.SYSTEM_DEFAULT, default.pathKind)
        val tcp = TcpProbeResult(
            "192.168.0.104", 8096, success = false, errorKind = FailureKind.REFUSED,
            errorMessage = "Connection refused", phase = TcpPhase.CONNECT,
        )
        val result = DiagnosticsEvaluator.evaluate(default, tcp = tcp)
        assertEquals(FailureLayer.DESTINATION, result.failureLayer)
        assertEquals(FailureKind.REFUSED, result.failureKind)
    }
}

class VpnObservationTest {
    private fun network(key: String, transport: NetworkTransport, vpn: Boolean, default: Boolean = false) = ObservedNetwork(
        runtimeKey = key,
        transport = transport,
        transports = listOf(transport),
        label = transport.label,
        isDefault = default,
        isVpn = vpn,
        capabilities = NetworkCapabilitiesModel(vpn = vpn, internet = true),
    )

    @Test
    fun classifiesNoVpnHonestly() {
        val snapshot = NetworkSnapshot(
            observedAtEpochMs = 100,
            networks = listOf(network("w", NetworkTransport.WIFI, false, true)),
            defaultNetworkKey = "w",
            isObserved = true,
        )
        val observation = VpnObservationClassifier.classify(snapshot)
        assertFalse(observation.vpnTransportObserved)
        assertEquals(VpnOwnerCategory.NONE, observation.owner)
        assertTrue(observation.summary.contains("does not prove no VPN is installed"))
    }

    @Test
    fun classifiesThirdPartyVpnAsUnknownOwner() {
        val snapshot = NetworkSnapshot(
            observedAtEpochMs = 100,
            networks = listOf(
                network("v", NetworkTransport.VPN, true, true),
                network("w", NetworkTransport.WIFI, false),
            ),
            defaultNetworkKey = "v",
            isObserved = true,
        )
        val observation = VpnObservationClassifier.classify(snapshot)
        assertTrue(observation.vpnTransportObserved)
        assertTrue(observation.defaultNetworkIsVpn)
        assertTrue(observation.isThirdPartyVpnObserved)
        assertEquals(VpnOwnerCategory.THIRD_PARTY_OR_UNKNOWN, observation.owner)
        assertTrue(observation.summary.contains("Third-party VPN: detected"))
    }

    @Test
    fun nonDefaultVpnNetworkStillCountsAsObserved() {
        val snapshot = NetworkSnapshot(
            networks = listOf(
                network("w", NetworkTransport.WIFI, false, true),
                network("v", NetworkTransport.VPN, true),
            ),
            defaultNetworkKey = "w",
            isObserved = true,
        )
        val observation = VpnObservationClassifier.classify(snapshot)
        assertTrue(observation.vpnTransportObserved)
        assertFalse(observation.defaultNetworkIsVpn)
        assertEquals(1, observation.vpnNetworkCount)
    }

    @Test
    fun networkSortingPutsDefaultThenRank() {
        val snapshot = NetworkSnapshot(
            networks = listOf(
                network("c", NetworkTransport.CELLULAR, false),
                network("w", NetworkTransport.WIFI, false),
                network("e", NetworkTransport.ETHERNET, false, default = true),
                network("v", NetworkTransport.VPN, true),
            ),
            defaultNetworkKey = "e",
        )
        assertEquals(listOf("e", "w", "c"), snapshot.nonVpnNetworks.map { it.runtimeKey })
        assertEquals(listOf("v"), snapshot.vpnNetworks.map { it.runtimeKey })
        assertEquals("e", snapshot.primaryPhysicalNetwork?.runtimeKey)
    }
}

class SettingsAndBaselineTest {
    @Test
    fun settingsNormalization() {
        val result = SettingsNormalizer.normalize(
            Settings(
                logLevel = "warning",
                foregroundPollSeconds = 1,
                backgroundCheckMinutes = 17,
                diagnosticTimeoutMs = 50_000,
                tunnelScope = TunnelScope.ONLY_THROUGH_VPN,
                operatingMode = OperatingMode.LOCALFLOW_VPN,
            ),
        )
        assertEquals("warn", result.settings.logLevel)
        assertEquals(5, result.settings.foregroundPollSeconds)
        assertEquals(30, result.settings.backgroundCheckMinutes)
        assertEquals(10_000, result.settings.diagnosticTimeoutMs)
        assertEquals(TunnelScope.ALL_EXCEPT_WI_FI_ONLY, result.settings.tunnelScope)
        assertTrue(result.repairs.isNotEmpty())

        val imported = SettingsNormalizer.normalizeForImport(Settings(operatingMode = OperatingMode.LOCALFLOW_VPN))
        assertEquals(OperatingMode.MONITOR, imported.settings.operatingMode)
        assertTrue(imported.repairs.any { it.contains("normalized to MONITOR") })
        assertNotNull(result.settings)
    }

    @Test
    fun baselineInspection() {
        val rule = AppRule(
            id = "1", name = "App", packageName = "com.example.app",
            baseline = PackageBaseline(10, "1.0", 500), createdAtEpochMs = 0, updatedAtEpochMs = 0,
        )
        assertEquals(PackageState.OK, BaselineInspector.inspect(rule, InstalledApp("com.example.app", "App", "1.0", 10, 500)).state)
        assertEquals(PackageState.CHANGED, BaselineInspector.inspect(rule, InstalledApp("com.example.app", "App", "1.1", 11, 500)).state)
        assertEquals(PackageState.CHANGED, BaselineInspector.inspect(rule, InstalledApp("com.example.app", "App", "1.0", 10, 600)).state)
        assertEquals(PackageState.MISSING, BaselineInspector.inspect(rule, null).state)
        assertEquals(PackageState.CHANGED, BaselineInspector.inspect(rule.copy(baseline = null), InstalledApp("com.example.app", "App", "1.0", 10, 500)).state)
    }
}
