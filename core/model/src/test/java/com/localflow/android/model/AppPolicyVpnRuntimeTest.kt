package com.localflow.android.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppPolicyVpnRuntimeTest {
    private val own = "com.localflow.android"
    private val profile = VpnProfileSummary(
        endpointHost = "vpn.example.test",
        endpointPort = 51820,
        interfaceAddressCount = 1,
        dnsServerCount = 1,
        mtu = 1280,
        peerCount = 1,
        ipv4DefaultRoute = true,
        ipv6DefaultRoute = false,
        importedAtEpochMs = 1,
    )

    private fun plan(
        scope: TunnelScope = TunnelScope.ALL_EXCEPT_WI_FI_ONLY,
        rules: List<Pair<String, VpnPolicy>> = listOf(
            "com.example.through" to VpnPolicy.THROUGH_VPN,
            "com.example.bypass" to VpnPolicy.BYPASS_VPN,
            "com.example.default" to VpnPolicy.DEFAULT,
        ),
        installed: Set<String> = setOf(
            "com.example.through",
            "com.example.bypass",
            "com.example.default",
        ),
    ): VpnPolicyPlan = VpnPolicyCompiler.compile(
        VpnPolicyCompiler.Input(
            scope = scope,
            ownPackageName = own,
            appRules = rules.mapIndexed { index, pair ->
                AppRule(
                    id = "rule$index",
                    name = pair.first,
                    packageName = pair.first,
                    vpnPolicy = pair.second,
                    baseline = PackageBaseline(1, "1.0", 1),
                    createdAtEpochMs = 1,
                    updatedAtEpochMs = 1,
                )
            },
            installedPackages = installed,
        ),
    )

    private fun runtime(
        plan: VpnPolicyPlan,
        session: VpnSessionState = VpnSessionState.ESTABLISHED,
        fingerprintOverride: String? = null,
    ) = VpnRuntimeSnapshot(
        engineAvailable = true,
        session = session,
        profile = profile,
        activePlanRevision = 1,
        activePlanFingerprint = if (session == VpnSessionState.ESTABLISHED) {
            fingerprintOverride ?: plan.fingerprint
        } else {
            null
        },
        activePlanScope = plan.scopeKind,
        activePlanExplicitPackages = plan.explicitPackages,
        activePlanSummary = "${plan.scopeKind.label} · ${plan.explicitPackages.size} package(s)",
        updatedAtEpochMs = 100,
    )

    private fun evaluate(
        network: NetworkPolicy,
        vpn: VpnPolicy,
        packageName: String,
        plan: VpnPolicyPlan,
        runtime: VpnRuntimeSnapshot,
        enabled: Boolean = true,
        lockdownEnabled: Boolean? = null,
        packageState: PackageState = PackageState.OK,
        thirdParty: Boolean = false,
    ): AppPolicyEvaluation = AppPolicyEvaluator.evaluate(
        selection = AppPolicySelection(network, vpn),
        enabled = enabled,
        context = PolicyEvaluationContext(
            operatingMode = OperatingMode.LOCALFLOW_VPN,
            localFlowVpnAvailable = true,
            localFlowOwnsActiveVpn = !thirdParty && runtime.session.isActive,
            wifiAvailable = true,
            cellularAvailable = true,
            vpn = VpnObservation(
                vpnTransportObserved = true,
                defaultNetworkIsVpn = !thirdParty,
                vpnNetworkCount = 1,
                owner = if (thirdParty) VpnOwnerCategory.THIRD_PARTY_OR_UNKNOWN else VpnOwnerCategory.LOCALFLOW,
            ),
            packageState = packageState,
            ownPackageName = own,
            vpnRuntime = runtime,
            activePlan = plan,
            lockdownEnabled = lockdownEnabled,
        ),
        packageName = packageName,
    )

    @Test
    fun throughVpnAppIsEnforcedByEstablishedInterfacePlan() {
        val plan = plan()
        val evaluation = evaluate(
            NetworkPolicy.SYSTEM_DEFAULT,
            VpnPolicy.THROUGH_VPN,
            "com.example.through",
            plan,
            runtime(plan),
        )
        assertEquals(PolicyExecutionResult.ENFORCED, evaluation.result)
        assertEquals(PolicyExecutionResult.ENFORCED, evaluation.vpn.result)
        assertTrue(evaluation.vpn.reason.contains("Established") || evaluation.vpn.reason.contains("established"))
        assertTrue(evaluation.vpn.reason.contains("System-enforced interface membership"))
        assertTrue(evaluation.vpn.reason.contains("No WireGuard handshake has been observed yet"))
        assertTrue(evaluation.conflicts.none { it.severity == PolicyConflictSeverity.WARNING })
    }

    @Test
    fun enforcedIsNotClaimedForAnotherTeamsShotOrWhenPlanIsStale() {
        val plan = plan()
        val stable = runtime(plan)
        // Package set to Through but plan without it is not the current plan: must block, not enforce.
        val bypassedInPlan = plan(
            rules = listOf(
                "com.example.through" to VpnPolicy.BYPASS_VPN,
                "com.example.bypass" to VpnPolicy.BYPASS_VPN,
                "com.example.default" to VpnPolicy.DEFAULT,
            ),
        )
        val stale = evaluate(
            NetworkPolicy.SYSTEM_DEFAULT,
            VpnPolicy.THROUGH_VPN,
            "com.example.through",
            plan,
            stable.copy(activePlanFingerprint = bypassedInPlan.fingerprint),
        )
        assertEquals(PolicyExecutionResult.BLOCKED, stale.result)
        assertTrue(stale.conflicts.any { it.kind == PolicyConflictKind.VPN_PLAN_NOT_CURRENT })

        val blockedSession = evaluate(
            NetworkPolicy.SYSTEM_DEFAULT,
            VpnPolicy.THROUGH_VPN,
            "com.example.through",
            plan,
            stable.copy(session = VpnSessionState.BLOCKED_OR_FAILED, lastError = "TUN creation failed"),
        )
        assertEquals(PolicyExecutionResult.BLOCKED, blockedSession.result)
        assertTrue(blockedSession.vpn.reason.contains("TUN creation failed"))

        val disconnected = evaluate(
            NetworkPolicy.SYSTEM_DEFAULT,
            VpnPolicy.THROUGH_VPN,
            "com.example.through",
            plan,
            stable.copy(session = VpnSessionState.DISCONNECTED, activePlanFingerprint = null),
        )
        assertEquals(PolicyExecutionResult.CONFIGURED_ONLY, disconnected.result)
        assertTrue(disconnected.conflicts.any { it.kind == PolicyConflictKind.VPN_NOT_CONNECTED })

        val noProfile = evaluate(
            NetworkPolicy.SYSTEM_DEFAULT,
            VpnPolicy.THROUGH_VPN,
            "com.example.through",
            plan,
            stable.copy(profile = null),
        )
        assertEquals(PolicyExecutionResult.CONFIGURED_ONLY, noProfile.result)
        assertTrue(noProfile.conflicts.any { it.kind == PolicyConflictKind.VPN_PROFILE_MISSING })
    }

    @Test
    fun bypassVpnAppIsExcludedFromInterfacePlanAndLockdownHonesty() {
        val plan = plan()
        val unknownLockdown = evaluate(
            NetworkPolicy.SYSTEM_DEFAULT,
            VpnPolicy.BYPASS_VPN,
            "com.example.bypass",
            plan,
            runtime(plan),
        )
        assertEquals(PolicyExecutionResult.ENFORCED, unknownLockdown.result)
        assertTrue(unknownLockdown.vpn.reason.contains("Excluded from the established"))
        assertTrue(unknownLockdown.vpn.reason.contains("not currently observable"))
        assertTrue(unknownLockdown.conflicts.any { it.kind == PolicyConflictKind.VPN_LOCKDOWN_UNOBSERVABLE })

        val lockdownOn = evaluate(
            NetworkPolicy.SYSTEM_DEFAULT,
            VpnPolicy.BYPASS_VPN,
            "com.example.bypass",
            plan,
            runtime(plan),
            lockdownEnabled = true,
        )
        assertEquals(PolicyExecutionResult.BLOCKED, lockdownOn.result)
        assertTrue(lockdownOn.vpn.reason.contains("lockdown is enabled"))

        val lockdownOff = evaluate(
            NetworkPolicy.SYSTEM_DEFAULT,
            VpnPolicy.BYPASS_VPN,
            "com.example.bypass",
            plan,
            runtime(plan),
            lockdownEnabled = false,
        )
        assertEquals(PolicyExecutionResult.ENFORCED, lockdownOff.result)
        assertTrue(lockdownOff.vpn.reason.contains("reports system lockdown disabled"))
        assertTrue(lockdownOff.conflicts.none { it.kind == PolicyConflictKind.VPN_LOCKDOWN_UNOBSERVABLE })
    }

    @Test
    fun allowedScopeOnlyEnforcesListedThroughApps() {
        val plan = plan(
            scope = TunnelScope.ONLY_THROUGH_VPN,
            installed = setOf("com.example.through", "com.example.default"),
        )
        assertEquals(listOf("com.example.through"), plan.explicitPackages)
        val enabled = evaluate(
            NetworkPolicy.SYSTEM_DEFAULT,
            VpnPolicy.THROUGH_VPN,
            "com.example.through",
            plan,
            runtime(plan),
        )
        assertEquals(PolicyExecutionResult.ENFORCED, enabled.result)

        val outside = evaluate(
            NetworkPolicy.SYSTEM_DEFAULT,
            VpnPolicy.THROUGH_VPN,
            "com.example.default",
            plan,
            runtime(plan),
        )
        assertEquals(PolicyExecutionResult.BLOCKED, outside.result)
        assertTrue(outside.vpn.reason.contains("outside the tunnel"))

        val defaultApp = evaluate(
            NetworkPolicy.SYSTEM_DEFAULT,
            VpnPolicy.DEFAULT,
            "com.example.default",
            plan,
            runtime(plan),
        )
        assertEquals(PolicyExecutionResult.CONFIGURED_ONLY, defaultApp.result)
        assertTrue(defaultApp.vpn.reason.contains("Follows the active VPN's behavior"))
    }

    @Test
    fun wifiAndMobilePoliciesCombineWithVpnAsPartiallySupported() {
        val plan = plan()
        val through = evaluate(
            NetworkPolicy.WIFI_ONLY,
            VpnPolicy.THROUGH_VPN,
            "com.example.through",
            plan,
            runtime(plan),
        )
        assertEquals(PolicyExecutionResult.PARTIALLY_SUPPORTED, through.result)
        assertEquals(PolicyExecutionResult.UNSUPPORTED, through.network.result)
        assertEquals(PolicyExecutionResult.ENFORCED, through.vpn.result)
        assertTrue(through.network.reason.contains("no public API"))

        val bypass = evaluate(
            NetworkPolicy.MOBILE_DATA_ONLY,
            VpnPolicy.BYPASS_VPN,
            "com.example.bypass",
            plan,
            runtime(plan),
            lockdownEnabled = false,
        )
        assertEquals(PolicyExecutionResult.PARTIALLY_SUPPORTED, bypass.result)

        val bothUnsupported = evaluate(
            NetworkPolicy.WIFI_ONLY,
            VpnPolicy.DEFAULT,
            "com.example.default",
            plan,
            runtime(plan),
        )
        assertEquals(PolicyExecutionResult.UNSUPPORTED, bothUnsupported.result)

        val savedOnly = evaluate(
            NetworkPolicy.SYSTEM_DEFAULT,
            VpnPolicy.DEFAULT,
            "com.example.default",
            plan,
            runtime(plan),
        )
        assertEquals(PolicyExecutionResult.CONFIGURED_ONLY, savedOnly.result)
    }

    @Test
    fun ownPackageAndDisabledPoliciesAreNeverEnforced() {
        val plan = plan()
        val ownEval = evaluate(
            NetworkPolicy.SYSTEM_DEFAULT,
            VpnPolicy.THROUGH_VPN,
            own,
            plan,
            runtime(plan),
        )
        assertEquals(PolicyExecutionResult.BLOCKED, ownEval.result)
        assertTrue(ownEval.vpn.reason.contains("always excluded"))

        val disabled = evaluate(
            NetworkPolicy.SYSTEM_DEFAULT,
            VpnPolicy.THROUGH_VPN,
            "com.example.through",
            plan,
            runtime(plan),
            enabled = false,
        )
        assertEquals(PolicyExecutionResult.CONFIGURED_ONLY, disabled.result)
        assertTrue(disabled.conflicts.any { it.kind == PolicyConflictKind.POLICY_DISABLED })
    }

    @Test
    fun missingPackageAndMonitorModeNeverBlameVpnEnforcement() {
        val plan = plan()
        val missing = evaluate(
            NetworkPolicy.SYSTEM_DEFAULT,
            VpnPolicy.THROUGH_VPN,
            "com.example.through",
            plan,
            runtime(plan),
            packageState = PackageState.MISSING,
        )
        assertEquals(PolicyExecutionResult.BLOCKED, missing.result)

        val monitor = AppPolicyEvaluator.evaluate(
            selection = AppPolicySelection(NetworkPolicy.SYSTEM_DEFAULT, VpnPolicy.THROUGH_VPN),
            enabled = true,
            context = PolicyEvaluationContext(
                operatingMode = OperatingMode.MONITOR,
                localFlowVpnAvailable = true,
                localFlowOwnsActiveVpn = true,
                wifiAvailable = true,
                cellularAvailable = true,
                vpn = VpnObservation(
                    vpnTransportObserved = true,
                    defaultNetworkIsVpn = true,
                    vpnNetworkCount = 1,
                    owner = VpnOwnerCategory.LOCALFLOW,
                ),
                packageState = PackageState.OK,
                ownPackageName = own,
                vpnRuntime = runtime(plan),
                activePlan = plan,
            ),
            packageName = "com.example.through",
        )
        assertEquals(PolicyExecutionResult.CONFIGURED_ONLY, monitor.result)
        assertFalse(monitor.result == PolicyExecutionResult.ENFORCED)
        assertTrue(monitor.enforcementCapability.contains("Monitor Mode") || monitor.enforcementCapability.contains("LocalFlow owns the active VPN"))
    }

    @Test
    fun thirdPartyVpnCannotBeReconfiguredByLocalFlow() {
        val plan = plan()
        val runtime = runtime(plan).copy(
            session = VpnSessionState.DISCONNECTED,
            profile = null,
            activePlanFingerprint = null,
        )
        val through = evaluate(
            NetworkPolicy.SYSTEM_DEFAULT,
            VpnPolicy.THROUGH_VPN,
            "com.example.through",
            plan,
            runtime,
            thirdParty = true,
        )
        assertEquals(PolicyExecutionResult.VERIFICATION_REQUIRED, through.result)
        assertTrue(through.conflicts.any { it.kind == PolicyConflictKind.VPN_ACTIVE_NOT_OWNED })
        assertTrue(through.vpn.reason.contains("cannot verify another app's route"))

        val bypass = evaluate(
            NetworkPolicy.SYSTEM_DEFAULT,
            VpnPolicy.BYPASS_VPN,
            "com.example.bypass",
            plan,
            runtime,
            thirdParty = true,
        )
        assertEquals(PolicyExecutionResult.UNSUPPORTED, bypass.result)
        assertTrue(bypass.vpn.reason.contains("does not own"))
    }
}
