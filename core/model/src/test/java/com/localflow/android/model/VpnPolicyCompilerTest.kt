package com.localflow.android.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VpnPolicyCompilerTest {
    private val own = "com.localflow.android"

    private fun rule(
        id: String,
        pkg: String,
        vpn: VpnPolicy,
        enabled: Boolean = true,
        network: NetworkPolicy = NetworkPolicy.SYSTEM_DEFAULT,
    ) = AppRule(
        id = id,
        name = pkg,
        packageName = pkg,
        networkPolicy = network,
        vpnPolicy = vpn,
        enabled = enabled,
        baseline = PackageBaseline(1, "1.0", 1),
        createdAtEpochMs = 1,
        updatedAtEpochMs = 1,
    )

    @Test
    fun disallowedScopeExcludesOwnPackageAndInstalledBypassApps() {
        val input = VpnPolicyCompiler.Input(
            scope = TunnelScope.ALL_EXCEPT_WI_FI_ONLY,
            ownPackageName = own,
            appRules = listOf(
                rule("a", "com.example.through", VpnPolicy.THROUGH_VPN),
                rule("b", "com.example.bypass", VpnPolicy.BYPASS_VPN),
                rule("c", "com.example.default", VpnPolicy.DEFAULT),
                rule("d", "com.example.disabled", VpnPolicy.BYPASS_VPN, enabled = false),
                rule("e", "com.example.missing", VpnPolicy.BYPASS_VPN),
                rule("f", own, VpnPolicy.THROUGH_VPN),
            ),
            installedPackages = setOf(
                "com.example.through",
                "com.example.bypass",
                "com.example.default",
                "com.example.disabled",
                own,
            ),
        )
        val plan = VpnPolicyCompiler.compile(input)
        assertTrue(plan.canEstablish)
        assertNull(plan.fatalReason)
        assertEquals(VpnAppScopeKind.DISALLOWED, plan.scopeKind)
        assertEquals(listOf("com.example.bypass", own), plan.explicitPackages)
        assertEquals(listOf("com.example.default", "com.example.through"), plan.tunneledPackages)
        assertEquals(listOf("com.example.bypass"), plan.bypassedPackages)
        assertEquals(listOf("com.example.default"), plan.defaultPackages)
        assertEquals(listOf("com.example.missing"), plan.missingPackages)
        assertTrue(plan.warnings.any { it.contains("com.example.missing") })
        assertTrue(plan.warnings.any { it.contains(own) })
        assertTrue(plan.routesThroughTunnel("com.example.through", own))
        assertTrue(plan.routesThroughTunnel("com.example.default", own))
        assertFalse(plan.routesThroughTunnel("com.example.bypass", own))
        assertFalse(plan.routesThroughTunnel(own, own))
        assertTrue(plan.routesOutsideTunnel("com.example.bypass", own))
        assertFalse(plan.routesOutsideTunnel("com.example.through", own))
        // A device package without a policy is inside the tunnel in disallowed scope.
        assertTrue(plan.routesThroughTunnel("com.example.unmanaged", own))
    }

    @Test
    fun allowedScopeIncludesOnlyInstalledEnabledThroughVpnApps() {
        val input = VpnPolicyCompiler.Input(
            scope = TunnelScope.ONLY_THROUGH_VPN,
            ownPackageName = own,
            appRules = listOf(
                rule("a", "com.example.through", VpnPolicy.THROUGH_VPN),
                rule("b", "com.example.through2", VpnPolicy.THROUGH_VPN),
                rule("c", "com.example.bypass", VpnPolicy.BYPASS_VPN),
                rule("d", "com.example.default", VpnPolicy.DEFAULT),
                rule("e", "com.example.through-disabled", VpnPolicy.THROUGH_VPN, enabled = false),
                rule("f", "com.example.through-missing", VpnPolicy.THROUGH_VPN),
            ),
            installedPackages = setOf(
                "com.example.through",
                "com.example.through2",
                "com.example.bypass",
                "com.example.default",
                "com.example.through-disabled",
            ),
        )
        val plan = VpnPolicyCompiler.compile(input)
        assertTrue(plan.canEstablish)
        assertEquals(VpnAppScopeKind.ALLOWED, plan.scopeKind)
        assertEquals(listOf("com.example.through", "com.example.through2"), plan.explicitPackages)
        assertTrue(plan.routesThroughTunnel("com.example.through", own))
        assertFalse(plan.routesThroughTunnel("com.example.bypass", own))
        assertFalse(plan.routesThroughTunnel("com.example.default", own))
        assertFalse(plan.routesThroughTunnel("com.example.unmanaged", own))
        assertFalse(plan.routesThroughTunnel(own, own))
        assertEquals(listOf("com.example.through-missing"), plan.missingPackages)
    }

    @Test
    fun emptyAllowedScopeIsFatalAndNeverEstablished() {
        val input = VpnPolicyCompiler.Input(
            scope = TunnelScope.ONLY_THROUGH_VPN,
            ownPackageName = own,
            appRules = listOf(
                rule("a", "com.example.bypass", VpnPolicy.BYPASS_VPN),
                rule("b", "com.example.through-disabled", VpnPolicy.THROUGH_VPN, enabled = false),
                rule("c", own, VpnPolicy.THROUGH_VPN),
            ),
            installedPackages = setOf(own),
        )
        val plan = VpnPolicyCompiler.compile(input)
        assertFalse(plan.canEstablish)
        assertNotNull(plan.fatalReason)
        assertTrue(plan.explicitPackages.isEmpty())
    }

    @Test
    fun networkPolicyIsIndependentFromVpnInclusion() {
        val rules = listOf(
            rule("a", "com.example.wifi-through", VpnPolicy.THROUGH_VPN, network = NetworkPolicy.WIFI_ONLY),
            rule("b", "com.example.mobile-bypass", VpnPolicy.BYPASS_VPN, network = NetworkPolicy.MOBILE_DATA_ONLY),
        )
        val installed = setOf("com.example.wifi-through", "com.example.mobile-bypass")
        val disallowed = VpnPolicyCompiler.compile(
            VpnPolicyCompiler.Input(TunnelScope.ALL_EXCEPT_WI_FI_ONLY, own, rules, installed),
        )
        assertEquals(listOf("com.example.mobile-bypass", own), disallowed.explicitPackages)
        assertTrue(disallowed.routesThroughTunnel("com.example.wifi-through", own))

        val allowed = VpnPolicyCompiler.compile(
            VpnPolicyCompiler.Input(TunnelScope.ONLY_THROUGH_VPN, own, rules, installed),
        )
        assertEquals(listOf("com.example.wifi-through"), allowed.explicitPackages)
        assertFalse(allowed.routesThroughTunnel("com.example.mobile-bypass", own))
    }

    @Test
    fun fingerprintIsStableAndChangesWithListOrScope() {
        val installed = setOf("com.example.a", "com.example.b")
        val rulesA = listOf(
            rule("1", "com.example.a", VpnPolicy.BYPASS_VPN),
            rule("2", "com.example.b", VpnPolicy.BYPASS_VPN),
        )
        val first = VpnPolicyCompiler.compile(
            VpnPolicyCompiler.Input(TunnelScope.ALL_EXCEPT_WI_FI_ONLY, own, rulesA, installed),
        )
        val reordered = VpnPolicyCompiler.compile(
            VpnPolicyCompiler.Input(TunnelScope.ALL_EXCEPT_WI_FI_ONLY, own, rulesA.reversed(), installed),
        )
        assertEquals(first.explicitPackages, reordered.explicitPackages)
        assertEquals(first.fingerprint, reordered.fingerprint)
        assertFalse(first.fingerprint.isBlank())

        val changed = VpnPolicyCompiler.compile(
            VpnPolicyCompiler.Input(
                TunnelScope.ALL_EXCEPT_WI_FI_ONLY,
                own,
                listOf(rule("1", "com.example.a", VpnPolicy.DEFAULT), rulesA[1]),
                installed,
            ),
        )
        assertNotEquals(first.fingerprint, changed.fingerprint)

        val otherScope = VpnPolicyCompiler.compile(
            VpnPolicyCompiler.Input(TunnelScope.ONLY_THROUGH_VPN, own, rulesA, installed),
        )
        assertNotEquals(first.fingerprint, otherScope.fingerprint)
    }

    @Test
    fun duplicateAndBlankRulesAreIgnoredWithWarnings() {
        val plan = VpnPolicyCompiler.compile(
            VpnPolicyCompiler.Input(
                scope = TunnelScope.ALL_EXCEPT_WI_FI_ONLY,
                ownPackageName = own,
                appRules = listOf(
                    rule("1", "com.example.a", VpnPolicy.BYPASS_VPN),
                    rule("2", "com.example.a", VpnPolicy.THROUGH_VPN),
                    rule("3", "   ", VpnPolicy.THROUGH_VPN),
                ),
                installedPackages = setOf("com.example.a"),
            ),
        )
        assertEquals(listOf("com.example.a", own), plan.explicitPackages)
        assertEquals(2, plan.warnings.size)
        assertTrue(plan.warnings.any { it.contains("Duplicate policy") })
        assertTrue(plan.warnings.any { it.contains("ignored") })
    }

    @Test
    fun runtimeSnapshotLabelsAndPlanCurrency() {
        val profile = VpnProfileSummary(
            endpointHost = "vpn.example.test",
            endpointPort = 51820,
            interfaceAddressCount = 2,
            dnsServerCount = 1,
            mtu = 1280,
            peerCount = 1,
            ipv4DefaultRoute = true,
            ipv6DefaultRoute = true,
            importedAtEpochMs = 10,
        )
        val empty = VpnRuntimeSnapshot()
        assertEquals("Not configured", empty.sessionLabel)
        assertEquals("Not configured", empty.upstreamLabel)
        assertEquals("No active plan", empty.planLabel)
        assertFalse(empty.planIsCurrent("abc"))

        val established = VpnRuntimeSnapshot(
            engineAvailable = true,
            session = VpnSessionState.ESTABLISHED,
            profile = profile,
            activePlanRevision = 2,
            activePlanFingerprint = "abc",
            activePlanSummary = "Disallowed-app list · 2 package(s)",
            lastHandshakeEpochMs = null,
            lockdownEnabled = false,
            alwaysOn = false,
            lockdownStateObservable = true,
        )
        assertEquals("Interface established", established.sessionLabel)
        assertEquals("No handshake observed yet", established.upstreamLabel)
        assertEquals("IPv4 + IPv6 full tunnel", profile.addressFamilyLabel)
        assertTrue(established.planIsCurrent("abc"))
        assertFalse(established.planIsCurrent("other"))
        assertEquals("System lockdown disabled (reported by LocalFlow's VPN service)", established.lockdownLabel)
        assertEquals("Not always-on", established.alwaysOnLabel)
        assertEquals(
            "WireGuard handshake observed",
            established.copy(lastHandshakeEpochMs = 99).upstreamLabel,
        )
    }
}
