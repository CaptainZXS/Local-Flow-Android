package com.localflow.android.model

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OnboardingModelsTest {
    @Test
    fun hostValidatorAcceptsIpv4Ipv6AndHostname() {
        assertEquals(
            HostValidation.Valid(HostKind.IPV4, "192.168.1.100"),
            ServerHostValidator.validate(" 192.168.1.100 "),
        )
        assertEquals(
            HostValidation.Valid(HostKind.IPV4, "127.0.0.1"),
            ServerHostValidator.validate("127.0.0.1"),
        )
        assertEquals(
            HostValidation.Valid(HostKind.IPV6, "fd00::100"),
            ServerHostValidator.validate("FD00::100"),
        )
        assertEquals(
            HostValidation.Valid(HostKind.HOSTNAME, "my-server.local"),
            ServerHostValidator.validate("My-Server.Local."),
        )
        assertEquals(
            HostValidation.Valid(HostKind.HOSTNAME, "localhost"),
            ServerHostValidator.validate("localhost"),
        )
    }

    @Test
    fun hostValidatorRejectsInvalidAddresses() {
        assertTrue(ServerHostValidator.validate("") is HostValidation.Invalid)
        assertTrue(ServerHostValidator.validate("192.168.1.256") is HostValidation.Invalid)
        assertTrue(ServerHostValidator.validate("192.168.01.10") is HostValidation.Invalid)
        assertTrue(ServerHostValidator.validate("0.0.0.0") is HostValidation.Invalid)
        assertTrue(ServerHostValidator.validate("http://192.168.1.100") is HostValidation.Invalid)
        assertTrue(ServerHostValidator.validate("192.168.1.100/24") is HostValidation.Invalid)
        assertTrue(ServerHostValidator.validate("fe80::1::2") is HostValidation.Invalid)
        assertTrue(ServerHostValidator.validate("-bad-host") is HostValidation.Invalid)
        assertTrue(ServerHostValidator.validate("bad host") is HostValidation.Invalid)
    }

    @Test
    fun serverTargetValidatorValidatesPortAndNormalizes() {
        val valid = ServerTargetValidator.validate(
            ServerTargetDraft(displayName = "  Living room PC ", host = " 192.168.1.100 ", portText = " 8096 "),
        )
        assertTrue(valid.isValid)
        assertEquals("192.168.1.100", valid.normalizedHost)
        assertEquals(8096, valid.normalizedPort)
        assertEquals("Living room PC", valid.normalizedName)

        val missingPort = ServerTargetValidator.validate(
            ServerTargetDraft(host = "192.168.1.100", portText = ""),
        )
        assertFalse(missingPort.isValid)
        assertNotNull(missingPort.portError)

        val wrongPort = ServerTargetValidator.validate(
            ServerTargetDraft(host = "192.168.1.100", portText = "70000"),
        )
        assertFalse(wrongPort.isValid)
        assertNotNull(wrongPort.portError)

        val badHost = ServerTargetValidator.validate(
            ServerTargetDraft(host = "not valid", portText = "8096"),
        )
        assertFalse(badHost.isValid)
        assertNotNull(badHost.hostError)
    }

    @Test
    fun vpnDetectionComesOnlyFromObservedNetworkState() {
        val notObserved = NetworkSnapshot(isObserved = false)
        assertEquals(
            VpnDetectionStatus.CHECKING,
            VpnDetectionState.evaluate(notObserved, VpnObservation(), isLoading = true),
        )
        assertEquals(
            VpnDetectionStatus.UNKNOWN,
            VpnDetectionState.evaluate(
                NetworkSnapshot(isObserved = false, error = "denied"),
                VpnObservation(),
                isLoading = false,
            ),
        )
        val wifi = ObservedNetwork(
            runtimeKey = "wifi1",
            transport = NetworkTransport.WIFI,
            transports = listOf(NetworkTransport.WIFI),
            label = "Wi-Fi",
            isDefault = true,
            isVpn = false,
            capabilities = NetworkCapabilitiesModel(internet = true),
        )
        val snapshot = NetworkSnapshot(
            observedAtEpochMs = 100,
            networks = listOf(wifi),
            defaultNetworkKey = "wifi1",
            isObserved = true,
        )
        assertEquals(
            VpnDetectionStatus.NOT_DETECTED,
            VpnDetectionState.evaluate(snapshot, VpnObservationClassifier.classify(snapshot), isLoading = false),
        )
        val vpnNetwork = wifi.copy(
            runtimeKey = "vpn1",
            transport = NetworkTransport.VPN,
            transports = listOf(NetworkTransport.VPN),
            label = "VPN network",
            isVpn = true,
            capabilities = NetworkCapabilitiesModel(internet = true, vpn = true),
        )
        val vpnSnapshot = snapshot.copy(networks = listOf(vpnNetwork), defaultNetworkKey = "vpn1")
        assertEquals(
            VpnDetectionStatus.DETECTED,
            VpnDetectionState.evaluate(vpnSnapshot, VpnObservationClassifier.classify(vpnSnapshot), isLoading = false),
        )
        // User declaration is not an input to detection; verified by the function signature.
        assertEquals(VpnUserChoice.YES, VpnUserChoice.fromWire("YES"))
        assertEquals(VpnUserChoice.NO, VpnUserChoice.fromWire("NO"))
        assertNull(VpnUserChoice.fromWire("maybe"))
    }

    @Test
    fun evaluatorReportsWifiReachableWithActualDuration() {
        val request = ServerConnectivityRequest("192.168.1.100", 8096, 2000)
        val defaultPath = path("default", "Default network", success = true, duration = 40, local = "192.168.1.50:1234")
        val wifiPath = path(
            "wifi", "Wi-Fi", bound = true, success = true, duration = 18, local = "192.168.1.50:1235",
        )
        val report = ServerConnectivityEvaluator.evaluate(
            request = request,
            defaultPath = defaultPath,
            wifiPath = wifiPath,
            otherPaths = emptyList(),
            vpnObserved = true,
            defaultNetworkIsVpn = true,
            defaultNetworkLabel = "VPN network",
            wifiConnected = true,
            resolvedAddresses = listOf("192.168.1.100"),
            hostnameWasResolved = false,
            totalDurationMs = 90,
        )
        assertEquals(ServerConnectivityOutcome.WIFI_REACHABLE, report.outcome)
        assertEquals("Wi-Fi connection successful", report.headline)
        assertEquals(18L, report.successPath?.durationMs)
        assertTrue(report.explanation.contains("does not prove"))
        assertTrue(report.warnings.any { it.contains("does not prove which network another application uses") })
        assertEquals(90L, report.durationMs)
    }

    @Test
    fun evaluatorDistinguishesDefaultOnlyFromWifi() {
        val request = ServerConnectivityRequest("192.168.1.100", 8096)
        val report = ServerConnectivityEvaluator.evaluate(
            request = request,
            defaultPath = path("default", "Default network", success = true, duration = 55),
            wifiPath = path(
                "wifi", "Wi-Fi", bound = true, success = false, failureKind = FailureKind.UNREACHABLE,
            ),
            otherPaths = emptyList(),
            vpnObserved = true,
            defaultNetworkIsVpn = true,
            defaultNetworkLabel = "VPN network",
            wifiConnected = true,
            resolvedAddresses = listOf("192.168.1.100"),
            hostnameWasResolved = false,
        )
        assertEquals(ServerConnectivityOutcome.DEFAULT_NETWORK_REACHABLE, report.outcome)
        assertFalse(report.wifiReachable)
        assertTrue(report.explanation.contains("Wi-Fi-specific connectivity could not be confirmed"))
        assertTrue(report.explanation.contains("VPN"))
    }

    @Test
    fun evaluatorNeverTurnsFailureIntoSuccess() {
        val request = ServerConnectivityRequest("192.168.1.100", 8096, 1500)
        val refused = ServerConnectivityEvaluator.evaluate(
            request = request,
            defaultPath = path("default", "Default network", success = false, failureKind = FailureKind.REFUSED),
            wifiPath = path("wifi", "Wi-Fi", bound = true, success = false, failureKind = FailureKind.REFUSED),
            otherPaths = emptyList(),
            vpnObserved = false,
            defaultNetworkIsVpn = false,
            defaultNetworkLabel = "Wi-Fi",
            wifiConnected = true,
            resolvedAddresses = listOf("192.168.1.100"),
            hostnameWasResolved = false,
        )
        assertEquals(ServerConnectivityOutcome.UNREACHABLE, refused.outcome)
        assertFalse(refused.anyReachable)
        assertTrue(refused.explanation.contains("connection refused", ignoreCase = true))
        assertTrue(refused.troubleshooting.any { it.contains("running") })

        val dns = ServerConnectivityEvaluator.evaluate(
            request = ServerConnectivityRequest("media.local", 8096, 1500),
            defaultPath = path(
                "default", "Default network", success = false, failureKind = FailureKind.DNS_FAILURE, dns = true,
            ),
            wifiPath = null,
            otherPaths = emptyList(),
            vpnObserved = false,
            defaultNetworkIsVpn = false,
            defaultNetworkLabel = "Wi-Fi",
            wifiConnected = false,
            resolvedAddresses = emptyList(),
            hostnameWasResolved = false,
        )
        assertEquals(ServerConnectivityOutcome.UNREACHABLE, dns.outcome)
        assertTrue(dns.explanation.contains("DNS resolution failed"))
        assertTrue(dns.troubleshooting.any { it.contains("IP address directly") })
    }

    @Test
    fun evaluatorExplainsVpnAndIncompleteCases() {
        val request = ServerConnectivityRequest("192.168.1.100", 8096, 1500)
        val vpnReport = ServerConnectivityEvaluator.evaluate(
            request = request,
            defaultPath = path("default", "Default network", success = false, failureKind = FailureKind.TIMEOUT),
            wifiPath = path("wifi", "Wi-Fi", bound = true, success = false, failureKind = FailureKind.TIMEOUT),
            otherPaths = emptyList(),
            vpnObserved = true,
            defaultNetworkIsVpn = true,
            defaultNetworkLabel = "VPN network",
            wifiConnected = true,
            resolvedAddresses = listOf("192.168.1.100"),
            hostnameWasResolved = false,
        )
        assertEquals(ServerConnectivityOutcome.VPN_DETECTED_LOCAL_UNAVAILABLE, vpnReport.outcome)
        assertTrue(vpnReport.explanation.contains("timed out"))
        assertTrue(vpnReport.explanation.contains("cannot change another VPN"))
        assertTrue(vpnReport.troubleshooting.any { it.contains("split-tunneling") })

        val incomplete = ServerConnectivityEvaluator.evaluate(
            request = request,
            defaultPath = path(
                "default", "Default network", available = false, attempted = false,
                failureKind = FailureKind.NETWORK_UNAVAILABLE, notes = listOf("No default network."),
            ),
            wifiPath = null,
            otherPaths = emptyList(),
            vpnObserved = false,
            defaultNetworkIsVpn = false,
            defaultNetworkLabel = "No default network",
            wifiConnected = false,
            resolvedAddresses = emptyList(),
            hostnameWasResolved = false,
        )
        assertEquals(ServerConnectivityOutcome.INCOMPLETE, incomplete.outcome)
        assertFalse(incomplete.anyReachable)
        assertTrue(incomplete.explanation.contains("No default network"))
        assertTrue(incomplete.explanation.contains("Wi-Fi is not connected"))
    }

    @Test
    fun reportAndTargetSerializeRoundTrip() {
        val report = ServerConnectivityEvaluator.evaluate(
            request = ServerConnectivityRequest("192.168.1.100", 8096),
            defaultPath = path("default", "Default network", success = true),
            wifiPath = path("wifi", "Wi-Fi", bound = true, success = true),
            otherPaths = emptyList(),
            vpnObserved = false,
            defaultNetworkIsVpn = false,
            defaultNetworkLabel = "Wi-Fi",
            wifiConnected = true,
            resolvedAddresses = listOf("192.168.1.100"),
            hostnameWasResolved = false,
        )
        val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
        val encoded = json.encodeToString(report)
        val decoded = json.decodeFromString(ServerConnectivityReport.serializer(), encoded)
        assertEquals(report.outcome, decoded.outcome)
        assertEquals(report.endpointLabel, decoded.endpointLabel)
        assertEquals(report.wifiPath?.statusText, decoded.wifiPath?.statusText)

        val target = ServerTarget(
            id = "abc",
            displayName = "Media",
            host = "192.168.1.100",
            port = 8096,
            protocol = ServerProtocol.HTTP,
        )
        assertEquals(target, json.decodeFromString(ServerTarget.serializer(), json.encodeToString(target)))
    }

    private fun path(
        id: String,
        label: String,
        bound: Boolean = false,
        available: Boolean = true,
        attempted: Boolean = true,
        success: Boolean = false,
        duration: Long? = null,
        local: String? = null,
        failureKind: FailureKind? = null,
        dns: Boolean = false,
        notes: List<String> = emptyList(),
    ): PathProbeResult = PathProbeResult(
        pathId = id,
        label = label,
        boundToNetwork = bound,
        available = available,
        attempted = attempted,
        success = success,
        durationMs = duration,
        localAddress = local,
        failureKind = failureKind,
        dnsFailure = dns,
        notes = notes,
    )
}
