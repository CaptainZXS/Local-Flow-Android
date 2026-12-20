package com.localflow.android.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AppPolicyEvaluatorTest {
    private val baseContext = PolicyEvaluationContext(
        operatingMode = OperatingMode.MONITOR,
        localFlowVpnAvailable = false,
        wifiAvailable = true,
        cellularAvailable = true,
        vpn = VpnObservation(),
        packageState = PackageState.OK,
    )

    private val activeThirdPartyVpn = VpnObservation(
        vpnTransportObserved = true,
        defaultNetworkIsVpn = true,
        vpnNetworkCount = 1,
        owner = VpnOwnerCategory.THIRD_PARTY_OR_UNKNOWN,
    )

    private fun evaluate(
        network: NetworkPolicy,
        vpn: VpnPolicy,
        context: PolicyEvaluationContext = baseContext,
        enabled: Boolean = true,
    ): AppPolicyEvaluation = AppPolicyEvaluator.evaluate(AppPolicySelection(network, vpn), enabled, context)

    @Test
    fun everyCombinationIsEvaluableAndNoneClaimsEnforcement() {
        val results = mutableMapOf<Pair<NetworkPolicy, VpnPolicy>, PolicyExecutionResult>()
        NetworkPolicy.entries.forEach { network ->
            VpnPolicy.entries.forEach { vpn ->
                val evaluation = evaluate(network, vpn)
                results[network to vpn] = evaluation.result
                assertNotEquals(
                    "No enforcement mechanism exists in this build: $network + $vpn",
                    PolicyExecutionResult.ENFORCED,
                    evaluation.result,
                )
                assertTrue(evaluation.reason.isNotBlank())
                assertTrue(evaluation.enforcementCapability.isNotBlank())
                assertTrue(evaluation.verification.isNotBlank())
            }
        }
        assertEquals(9, results.size)
    }

    @Test
    fun systemDefaultAndDefaultVpnIsConfiguredOnly() {
        val evaluation = evaluate(NetworkPolicy.SYSTEM_DEFAULT, VpnPolicy.DEFAULT)
        assertEquals(PolicyExecutionResult.CONFIGURED_ONLY, evaluation.result)
        assertEquals(PolicyExecutionResult.CONFIGURED_ONLY, evaluation.network.result)
        assertEquals(PolicyExecutionResult.CONFIGURED_ONLY, evaluation.vpn.result)
        assertFalse(evaluation.isEnforced)
    }

    @Test
    fun perAppTransportSelectionIsUnsupportedEvenWhenTransportIsAvailable() {
        NetworkPolicy.entries
            .filter { it != NetworkPolicy.SYSTEM_DEFAULT }
            .forEach { network ->
                val evaluation = evaluate(network, VpnPolicy.DEFAULT)
                assertEquals(PolicyExecutionResult.UNSUPPORTED, evaluation.result)
                assertEquals(PolicyExecutionResult.UNSUPPORTED, evaluation.network.result)
            }
    }

    @Test
    fun unavailableWifiBlocksAndIsReportedAsConflict() {
        val evaluation = evaluate(
            NetworkPolicy.WIFI_ONLY,
            VpnPolicy.DEFAULT,
            baseContext.copy(wifiAvailable = false),
        )
        assertEquals(PolicyExecutionResult.BLOCKED, evaluation.result)
        assertEquals(PolicyExecutionResult.BLOCKED, evaluation.network.result)
        assertTrue(evaluation.conflicts.any { it.kind == PolicyConflictKind.WIFI_UNAVAILABLE })
    }

    @Test
    fun unavailableCellularBlocksAndIsReportedAsConflict() {
        val evaluation = evaluate(
            NetworkPolicy.MOBILE_DATA_ONLY,
            VpnPolicy.DEFAULT,
            baseContext.copy(cellularAvailable = false),
        )
        assertEquals(PolicyExecutionResult.BLOCKED, evaluation.result)
        assertTrue(evaluation.conflicts.any { it.kind == PolicyConflictKind.CELLULAR_UNAVAILABLE })
    }

    @Test
    fun thirdPartyVpnMakesBypassUnsupportedAndWarnsAboutLockdown() {
        val evaluation = evaluate(
            NetworkPolicy.SYSTEM_DEFAULT,
            VpnPolicy.BYPASS_VPN,
            baseContext.copy(vpn = activeThirdPartyVpn),
        )
        assertEquals(PolicyExecutionResult.UNSUPPORTED, evaluation.result)
        val kinds = evaluation.conflicts.map { it.kind }
        assertTrue(kinds.contains(PolicyConflictKind.VPN_ACTIVE_NOT_OWNED))
        assertTrue(kinds.contains(PolicyConflictKind.VPN_LOCKDOWN_MAY_BLOCK))
        assertTrue(kinds.contains(PolicyConflictKind.VPN_TUNNEL_NOT_RECONFIGURABLE))
        assertTrue(evaluation.vpn.reason.contains("lockdown"))
    }

    @Test
    fun thirdPartyVpnMakesThroughVpnRequireVerification() {
        val evaluation = evaluate(
            NetworkPolicy.SYSTEM_DEFAULT,
            VpnPolicy.THROUGH_VPN,
            baseContext.copy(vpn = activeThirdPartyVpn),
        )
        assertEquals(PolicyExecutionResult.VERIFICATION_REQUIRED, evaluation.result)
        assertTrue(evaluation.conflicts.any { it.kind == PolicyConflictKind.VPN_ACTIVE_NOT_OWNED })
        assertTrue(evaluation.vpn.reason.contains("cannot verify"))
    }

    @Test
    fun vpnDisconnectDuringOperationDropsTheVerificationVerdict() {
        val whileConnected = evaluate(
            NetworkPolicy.SYSTEM_DEFAULT,
            VpnPolicy.THROUGH_VPN,
            baseContext.copy(vpn = activeThirdPartyVpn),
        )
        val afterDisconnect = evaluate(
            NetworkPolicy.SYSTEM_DEFAULT,
            VpnPolicy.THROUGH_VPN,
            baseContext.copy(vpn = VpnObservation()),
        )
        assertEquals(PolicyExecutionResult.VERIFICATION_REQUIRED, whileConnected.result)
        assertEquals(PolicyExecutionResult.CONFIGURED_ONLY, afterDisconnect.result)
        assertTrue(afterDisconnect.conflicts.any { it.kind == PolicyConflictKind.NO_VPN_TRANSPORT })
    }

    @Test
    fun networkSwitchChangesOnlyTheNetworkDimension() {
        val onWifi = evaluate(NetworkPolicy.WIFI_ONLY, VpnPolicy.THROUGH_VPN, baseContext.copy(wifiAvailable = true))
        val withoutWifi = evaluate(NetworkPolicy.WIFI_ONLY, VpnPolicy.THROUGH_VPN, baseContext.copy(wifiAvailable = false))
        assertEquals(PolicyExecutionResult.UNSUPPORTED, onWifi.result)
        assertEquals(PolicyExecutionResult.BLOCKED, withoutWifi.result)
        assertEquals(onWifi.vpn.result, withoutWifi.vpn.result)
    }

    @Test
    fun disabledPolicyNeverClaimsEnforcement() {
        NetworkPolicy.entries.forEach { network ->
            VpnPolicy.entries.forEach { vpn ->
                val evaluation = evaluate(network, vpn, enabled = false)
                assertEquals(PolicyExecutionResult.CONFIGURED_ONLY, evaluation.result)
                assertTrue(evaluation.conflicts.any { it.kind == PolicyConflictKind.POLICY_DISABLED })
            }
        }
    }

    @Test
    fun missingPackageIsBlocked() {
        val evaluation = evaluate(
            NetworkPolicy.SYSTEM_DEFAULT,
            VpnPolicy.DEFAULT,
            baseContext.copy(packageState = PackageState.MISSING),
        )
        assertEquals(PolicyExecutionResult.BLOCKED, evaluation.result)
        assertTrue(evaluation.conflicts.any { it.kind == PolicyConflictKind.PACKAGE_UNAVAILABLE })
    }

    @Test
    fun changedPackageRequiresVerification() {
        val evaluation = evaluate(
            NetworkPolicy.SYSTEM_DEFAULT,
            VpnPolicy.DEFAULT,
            baseContext.copy(packageState = PackageState.CHANGED),
        )
        assertEquals(PolicyExecutionResult.VERIFICATION_REQUIRED, evaluation.result)
    }

    @Test
    fun ownedVpnStillCannotClaimEnforcementWithoutUpstreamEngine() {
        val evaluation = evaluate(
            NetworkPolicy.SYSTEM_DEFAULT,
            VpnPolicy.THROUGH_VPN,
            baseContext.copy(
                operatingMode = OperatingMode.LOCALFLOW_VPN,
                localFlowVpnAvailable = true,
                localFlowOwnsActiveVpn = true,
                vpn = activeThirdPartyVpn.copy(owner = VpnOwnerCategory.LOCALFLOW),
                ownPackageName = "com.localflow.android",
            ),
        )
        assertEquals(PolicyExecutionResult.VERIFICATION_REQUIRED, evaluation.result)
        assertTrue(evaluation.vpn.reason.contains("no upstream tunnel engine"))
    }

    @Test
    fun dimensionReasonsAreIndependent() {
        val wifiThrough = evaluate(NetworkPolicy.WIFI_ONLY, VpnPolicy.THROUGH_VPN)
        val wifiBypass = evaluate(NetworkPolicy.WIFI_ONLY, VpnPolicy.BYPASS_VPN)
        val mobileThrough = evaluate(NetworkPolicy.MOBILE_DATA_ONLY, VpnPolicy.THROUGH_VPN)
        assertEquals(wifiThrough.network.reason, wifiBypass.network.reason)
        assertTrue(wifiThrough.network.reason.contains("no public API"))
        assertTrue(mobileThrough.network.reason.contains("no public API"))
        assertNotEquals(wifiThrough.network.reason, mobileThrough.network.reason)
        assertEquals(wifiThrough.vpn.reason, wifiBypass.vpn.reason)
        assertNotEquals(
            evaluate(NetworkPolicy.SYSTEM_DEFAULT, VpnPolicy.THROUGH_VPN, baseContext.copy(vpn = activeThirdPartyVpn)).vpn.reason,
            evaluate(NetworkPolicy.SYSTEM_DEFAULT, VpnPolicy.BYPASS_VPN, baseContext.copy(vpn = activeThirdPartyVpn)).vpn.reason,
        )
    }
}
