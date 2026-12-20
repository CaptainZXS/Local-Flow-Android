package com.localflow.android.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.util.Locale

/**
 * Independent network-selection dimension of an application policy.
 *
 * These values describe what the user asked for. Whether Android can actually apply them is a
 * separate question answered by [AppPolicyEvaluator]; an ordinary app cannot pin another
 * application to a transport.
 */
@Serializable
enum class NetworkPolicy {
    @SerialName("SYSTEM_DEFAULT") SYSTEM_DEFAULT,
    @SerialName("WIFI_ONLY") WIFI_ONLY,
    @SerialName("MOBILE_DATA_ONLY") MOBILE_DATA_ONLY;

    val displayName: String
        get() = when (this) {
            SYSTEM_DEFAULT -> "System Default"
            WIFI_ONLY -> "Wi-Fi Only"
            MOBILE_DATA_ONLY -> "Mobile Data Only"
        }

    val badge: String
        get() = when (this) {
            SYSTEM_DEFAULT -> "SYSTEM"
            WIFI_ONLY -> "WI-FI ONLY"
            MOBILE_DATA_ONLY -> "MOBILE DATA"
        }

    val explanation: String
        get() = when (this) {
            SYSTEM_DEFAULT -> "Android selects the network with its normal network selection."
            WIFI_ONLY -> "Saved preference. Android has no public API to pin another app to Wi-Fi, and LocalFlow's WireGuard engine does not expose its underlying socket; not supported."
            MOBILE_DATA_ONLY -> "Saved preference. Android has no public API to pin another app to cellular data, and LocalFlow's WireGuard engine does not expose its underlying socket; not supported."
        }

    companion object {
        fun fromWire(value: String?): NetworkPolicy? {
            val normalized = value?.trim()?.uppercase(Locale.US) ?: return null
            return entries.firstOrNull { it.name == normalized || (normalized == "WI-FI_ONLY" && it == WIFI_ONLY) }
        }
    }
}

/** Independent VPN-routing dimension of an application policy. */
@Serializable
enum class VpnPolicy {
    @SerialName("DEFAULT") DEFAULT,
    @SerialName("THROUGH_VPN") THROUGH_VPN,
    @SerialName("BYPASS_VPN") BYPASS_VPN;

    val displayName: String
        get() = when (this) {
            DEFAULT -> "Default VPN Policy"
            THROUGH_VPN -> "Through VPN"
            BYPASS_VPN -> "Bypass VPN"
        }

    val badge: String
        get() = when (this) {
            DEFAULT -> "VPN DEFAULT"
            THROUGH_VPN -> "THROUGH VPN"
            BYPASS_VPN -> "BYPASS VPN"
        }

    val explanation: String
        get() = when (this) {
            DEFAULT -> "Follow the active scope or the active VPN's existing behavior."
            THROUGH_VPN -> "Include this app in LocalFlow VPN's interface plan when LocalFlow owns the active VPN. Saved only in Monitor Mode or with a third-party VPN."
            BYPASS_VPN -> "Exclude this app from LocalFlow VPN's interface plan when LocalFlow owns the active VPN. Saved only in Monitor Mode or with a third-party VPN."
        }

    companion object {
        fun fromWire(value: String?): VpnPolicy? {
            val normalized = value?.trim()?.uppercase(Locale.US) ?: return null
            return entries.firstOrNull { it.name == normalized }
        }
    }
}

/** A saved pair of independent policy dimensions. */
data class AppPolicySelection(
    val network: NetworkPolicy = NetworkPolicy.SYSTEM_DEFAULT,
    val vpn: VpnPolicy = VpnPolicy.DEFAULT,
) {
    val summaryLabel: String get() = "${network.displayName} · ${vpn.displayName}"
}

/**
 * Honest execution verdict for a policy combination. [ENFORCED] is produced only when Android
 * actually applied the policy through LocalFlow's established VPN interface plan (or the
 * network dimension is unsupported only for non-requested transport). It means system-enforced
 * interface membership, never per-app packet verification; Monitor Mode can never return it.
 */
enum class PolicyExecutionResult(val label: String) {
    ENFORCED("Enforced"),
    PARTIALLY_SUPPORTED("Partially supported"),
    CONFIGURED_ONLY("Saved preference only"),
    BLOCKED("Blocked"),
    UNSUPPORTED("Not supported"),
    VERIFICATION_REQUIRED("Verification required");

    val badge: String
        get() = when (this) {
            ENFORCED -> "ENFORCED"
            PARTIALLY_SUPPORTED -> "PARTIAL"
            CONFIGURED_ONLY -> "SAVED"
            BLOCKED -> "BLOCKED"
            UNSUPPORTED -> "UNSUPPORTED"
            VERIFICATION_REQUIRED -> "VERIFY"
        }
}

enum class PolicyConflictSeverity { INFO, WARNING }

enum class PolicyConflictKind {
    POLICY_DISABLED,
    PACKAGE_UNAVAILABLE,
    WIFI_UNAVAILABLE,
    CELLULAR_UNAVAILABLE,
    REQUESTED_TRANSPORT_UNAVAILABLE,
    VPN_ACTIVE_NOT_OWNED,
    VPN_LOCKDOWN_MAY_BLOCK,
    VPN_TUNNEL_NOT_RECONFIGURABLE,
    NO_VPN_TRANSPORT,
    NO_UPSTREAM_TUNNEL,
    VPN_PLAN_NOT_CURRENT,
    VPN_NOT_CONNECTED,
    VPN_PROFILE_MISSING,
    VPN_LOCKDOWN_UNOBSERVABLE,
}

data class PolicyConflict(
    val kind: PolicyConflictKind,
    val severity: PolicyConflictSeverity,
    val message: String,
)

/** One dimension's verdict with a human-readable reason. */
data class PolicyDimensionAssessment(
    val result: PolicyExecutionResult,
    val reason: String,
)

/**
 * Runtime inputs for evaluating a policy combination. Everything here is observed or configured
 * at evaluation time; nothing is persisted as part of the saved policy.
 */
data class PolicyEvaluationContext(
    val operatingMode: OperatingMode = OperatingMode.MONITOR,
    val localFlowVpnAvailable: Boolean = false,
    val localFlowOwnsActiveVpn: Boolean = false,
    /** null means "not observed"; false means observed as unavailable. */
    val wifiAvailable: Boolean? = null,
    /** null means "not observed"; false means observed as unavailable. */
    val cellularAvailable: Boolean? = null,
    val vpn: VpnObservation = VpnObservation(),
    val packageState: PackageState = PackageState.OK,
    /** LocalFlow's own package name; always excluded from its own tunnel. */
    val ownPackageName: String? = null,
    /** Live runtime snapshot of LocalFlow's VPN engine. Never persisted. */
    val vpnRuntime: VpnRuntimeSnapshot = VpnRuntimeSnapshot(),
    /** The currently compiled plan from saved policies (used to check the active plan). */
    val activePlan: VpnPolicyPlan? = null,
    /** null means "not observable"; true/false only when a source actually reported it. */
    val lockdownEnabled: Boolean? = null,
)

data class AppPolicyEvaluation(
    val result: PolicyExecutionResult,
    val reason: String,
    val network: PolicyDimensionAssessment,
    val vpn: PolicyDimensionAssessment,
    val conflicts: List<PolicyConflict> = emptyList(),
    val enforcementCapability: String = "",
    val verification: String = "",
) {
    val isEnforced: Boolean get() = result == PolicyExecutionResult.ENFORCED
    val conflictWarnings: List<PolicyConflict>
        get() = conflicts.filter { it.severity == PolicyConflictSeverity.WARNING }
}

/**
 * Central combination-policy engine. Evaluates the network and VPN dimensions independently and
 * then reports the combined verdict.
 *
 * [PolicyExecutionResult.ENFORCED] is only produced for the VPN dimension when:
 *  - LocalFlow VPN Mode is selected and the build contains a real VPN engine;
 *  - a tunnel profile is configured and the WireGuard-backed interface is established;
 *  - the established interface plan's fingerprint matches the currently compiled plan;
 *  - the managed package is actually excluded from or included in Android's interface list.
 *
 * `ENFORCED` means system-enforced interface-plan membership, never per-app packet capture.
 * The network dimension can never be `ENFORCED` for WIFI_ONLY/MOBILE_DATA_ONLY because Android
 * has no public per-app transport API and the selected engine cannot pin another app or its
 * upstream socket.
 */
object AppPolicyEvaluator {
    private const val MONITOR_ENFORCEMENT =
        "No per-app network or VPN enforcement is active. Saved values are configuration only."

    fun evaluate(rule: AppRule, context: PolicyEvaluationContext): AppPolicyEvaluation =
        evaluate(
            selection = AppPolicySelection(rule.networkPolicy, rule.vpnPolicy),
            enabled = rule.enabled,
            context = context,
            packageName = rule.packageName,
        )

    fun evaluate(
        selection: AppPolicySelection,
        enabled: Boolean,
        context: PolicyEvaluationContext,
        packageName: String? = null,
    ): AppPolicyEvaluation {
        val conflicts = mutableListOf<PolicyConflict>()
        if (!enabled) {
            conflicts += PolicyConflict(
                PolicyConflictKind.POLICY_DISABLED,
                PolicyConflictSeverity.INFO,
                "The policy is disabled. Its saved values are kept but nothing is evaluated or applied.",
            )
        }
        if (context.packageState == PackageState.MISSING) {
            conflicts += PolicyConflict(
                PolicyConflictKind.PACKAGE_UNAVAILABLE,
                PolicyConflictSeverity.WARNING,
                "The managed package is not installed or not visible under Android package visibility rules.",
            )
        }

        val network = assessNetwork(selection.network, context, conflicts)
        val vpn = assessVpn(selection.vpn, packageName, context, conflicts)

        val result = when {
            !enabled -> PolicyExecutionResult.CONFIGURED_ONLY
            context.packageState == PackageState.MISSING -> PolicyExecutionResult.BLOCKED
            context.packageState == PackageState.CHANGED ->
                combineIfNetworkRelevant(selection.network, network.result, vpn.result, floor = PolicyExecutionResult.VERIFICATION_REQUIRED)
            else -> combineIfNetworkRelevant(selection.network, network.result, vpn.result)
        }

        val reason = when {
            !enabled -> "Policy disabled. The network and VPN selections are saved but not applied."
            context.packageState == PackageState.MISSING ->
                "The managed application is unavailable, so the policy cannot be attributed to it."
            context.packageState == PackageState.CHANGED ->
                "The installed package changed since the approved baseline. Review it before relying on this policy. " +
                    combinationReason(network, vpn)
            selection.network == NetworkPolicy.SYSTEM_DEFAULT -> vpn.reason
            else -> combinationReason(network, vpn)
        }

        return AppPolicyEvaluation(
            result = result,
            reason = reason,
            network = network,
            vpn = vpn,
            conflicts = conflicts,
            enforcementCapability = enforcementCapability(context),
            verification = verificationText(context),
        )
    }

    /**
     * NetworkPolicy.SYSTEM_DEFAULT requests no restriction at all, so it is neutral in the
     * combined verdict: the VPN dimension decides. WIFI_ONLY / MOBILE_DATA_ONLY are independent
     * restrictions and combine with the VPN verdict.
     */
    private fun combineIfNetworkRelevant(
        networkPolicy: NetworkPolicy,
        networkResult: PolicyExecutionResult,
        vpnResult: PolicyExecutionResult,
        floor: PolicyExecutionResult? = null,
    ): PolicyExecutionResult {
        if (floor != null && floor != PolicyExecutionResult.ENFORCED && networkPolicy == NetworkPolicy.SYSTEM_DEFAULT) {
            return when {
                networkResult == PolicyExecutionResult.BLOCKED || vpnResult == PolicyExecutionResult.BLOCKED -> PolicyExecutionResult.BLOCKED
                else -> floor
            }
        }
        if (networkPolicy == NetworkPolicy.SYSTEM_DEFAULT) {
            return vpnResult
        }
        return combine(networkResult, vpnResult, floor)
    }

    private fun assessNetwork(
        policy: NetworkPolicy,
        context: PolicyEvaluationContext,
        conflicts: MutableList<PolicyConflict>,
    ): PolicyDimensionAssessment = when (policy) {
        NetworkPolicy.SYSTEM_DEFAULT -> PolicyDimensionAssessment(
            PolicyExecutionResult.CONFIGURED_ONLY,
            "System Default matches Android's normal network selection. LocalFlow applies no per-app transport control and none is needed.",
        )
        NetworkPolicy.WIFI_ONLY -> {
            if (context.wifiAvailable == false) {
                conflicts += PolicyConflict(
                    PolicyConflictKind.WIFI_UNAVAILABLE,
                    PolicyConflictSeverity.WARNING,
                    "Wi-Fi is not available right now. Even if it returns, LocalFlow cannot pin another app to it.",
                )
                PolicyDimensionAssessment(
                    PolicyExecutionResult.BLOCKED,
                    "Wi-Fi is unavailable, and Android offers no supported per-app API to require it.",
                )
            } else {
                PolicyDimensionAssessment(
                    PolicyExecutionResult.UNSUPPORTED,
                    "Android has no public API that pins another application to Wi-Fi, and the selected WireGuard engine " +
                        "does not expose its tunnel socket or underlying-network selection to LocalFlow. " +
                        if (context.wifiAvailable == true) {
                            "Wi-Fi is available, but LocalFlow can only bind its own diagnostic sockets; it cannot change the managed app's network."
                        } else {
                            "Wi-Fi availability has not been observed. LocalFlow can only bind its own diagnostic sockets; it cannot change the managed app's network."
                        },
                )
            }
        }
        NetworkPolicy.MOBILE_DATA_ONLY -> {
            if (context.cellularAvailable == false) {
                conflicts += PolicyConflict(
                    PolicyConflictKind.CELLULAR_UNAVAILABLE,
                    PolicyConflictSeverity.WARNING,
                    "Cellular data is not available right now. Even if it returns, LocalFlow cannot pin another app to it.",
                )
                PolicyDimensionAssessment(
                    PolicyExecutionResult.BLOCKED,
                    "Cellular data is unavailable, and Android offers no supported per-app API to require it.",
                )
            } else {
                PolicyDimensionAssessment(
                    PolicyExecutionResult.UNSUPPORTED,
                    "Android has no public API that pins another application to cellular data, and the selected WireGuard " +
                        "engine does not expose its tunnel socket or underlying-network selection to LocalFlow. " +
                        if (context.cellularAvailable == true) {
                            "Cellular data is available, but LocalFlow can only bind its own diagnostic sockets; it cannot change the managed app's network."
                        } else {
                            "Cellular availability has not been observed. LocalFlow can only bind its own diagnostic sockets; it cannot change the managed app's network."
                        },
                )
            }
        }
    }

    private fun assessVpn(
        policy: VpnPolicy,
        packageName: String?,
        context: PolicyEvaluationContext,
        conflicts: MutableList<PolicyConflict>,
    ): PolicyDimensionAssessment = when (policy) {
        VpnPolicy.DEFAULT -> PolicyDimensionAssessment(
            PolicyExecutionResult.CONFIGURED_ONLY,
            "Follows the active VPN's behavior. LocalFlow has no per-app VPN preference to apply.",
        )
        VpnPolicy.THROUGH_VPN, VpnPolicy.BYPASS_VPN ->
            assessVpnRouting(policy, packageName, context, conflicts)
    }

    private fun assessVpnRouting(
        policy: VpnPolicy,
        packageName: String?,
        context: PolicyEvaluationContext,
        conflicts: MutableList<PolicyConflict>,
    ): PolicyDimensionAssessment {
        val runtime = context.vpnRuntime
        val thirdPartyActive = (context.vpn.vpnTransportObserved || context.vpn.defaultNetworkIsVpn) &&
            !context.localFlowOwnsActiveVpn &&
            context.vpn.owner != VpnOwnerCategory.LOCALFLOW &&
            !runtime.ownsActiveVpn

        if (context.operatingMode == OperatingMode.LOCALFLOW_VPN) {
            return assessLocalFlowVpnRouting(policy, packageName, context, runtime, thirdPartyActive, conflicts)
        }

        // Monitor Mode: saved configuration only, plus honest third-party VPN limitations.
        if (thirdPartyActive) {
            conflicts += PolicyConflict(
                PolicyConflictKind.VPN_ACTIVE_NOT_OWNED,
                PolicyConflictSeverity.WARNING,
                "A VPN is active but LocalFlow does not own it. Android does not expose its split-tunnel list, " +
                    "so LocalFlow cannot add or remove this app.",
            )
            conflicts += PolicyConflict(
                PolicyConflictKind.VPN_TUNNEL_NOT_RECONFIGURABLE,
                PolicyConflictSeverity.WARNING,
                "Only the VPN application itself can reconfigure its tunnel. LocalFlow cannot change another VPN's routing.",
            )
            if (policy == VpnPolicy.BYPASS_VPN) {
                conflicts += PolicyConflict(
                    PolicyConflictKind.VPN_LOCKDOWN_MAY_BLOCK,
                    PolicyConflictSeverity.WARNING,
                    "If the active VPN uses always-on lockdown, Android blocks traffic outside it. " +
                        "LocalFlow cannot read the lockdown setting, so bypass cannot be guaranteed.",
                )
                return PolicyDimensionAssessment(
                    PolicyExecutionResult.UNSUPPORTED,
                    "Bypass VPN cannot be applied to a VPN LocalFlow does not own. " +
                        (if (context.vpn.defaultNetworkIsVpn) "The VPN is the default network; " else "") +
                        "lockdown may additionally block traffic outside it.",
                )
            }
            return PolicyDimensionAssessment(
                PolicyExecutionResult.VERIFICATION_REQUIRED,
                "A VPN is active. The app may already be routed through it, but LocalFlow cannot verify another " +
                    "app's route or change the VPN's policy.",
            )
        }
        conflicts += PolicyConflict(
            PolicyConflictKind.NO_VPN_TRANSPORT,
            PolicyConflictSeverity.INFO,
            "No active VPN transport is observed. The preference is stored for when LocalFlow VPN is connected.",
        )
        return PolicyDimensionAssessment(
            PolicyExecutionResult.CONFIGURED_ONLY,
            "No active VPN is observed, and LocalFlow is not connected in Monitor Mode. The preference is saved only.",
        )
    }

    private fun assessLocalFlowVpnRouting(
        policy: VpnPolicy,
        packageName: String?,
        context: PolicyEvaluationContext,
        runtime: VpnRuntimeSnapshot,
        thirdPartyActive: Boolean,
        conflicts: MutableList<PolicyConflict>,
    ): PolicyDimensionAssessment {
        if (!context.localFlowVpnAvailable || !runtime.engineAvailable) {
            conflicts += PolicyConflict(
                PolicyConflictKind.NO_UPSTREAM_TUNNEL,
                PolicyConflictSeverity.WARNING,
                "LocalFlow VPN Mode is selected but this build has no integrated tunnel engine.",
            )
            return PolicyDimensionAssessment(
                PolicyExecutionResult.VERIFICATION_REQUIRED,
                "LocalFlow VPN Mode is selected, but no upstream tunnel engine is integrated in this build, " +
                    "so the policy cannot be applied or verified.",
            )
        }
        if (thirdPartyActive) {
            conflicts += PolicyConflict(
                PolicyConflictKind.VPN_ACTIVE_NOT_OWNED,
                PolicyConflictSeverity.WARNING,
                "Another VPN is active while LocalFlow VPN is not connected. LocalFlow cannot change another VPN's routing.",
            )
            conflicts += PolicyConflict(
                PolicyConflictKind.VPN_TUNNEL_NOT_RECONFIGURABLE,
                PolicyConflictSeverity.WARNING,
                "Only the VPN application itself can reconfigure its tunnel.",
            )
            if (policy == VpnPolicy.BYPASS_VPN) {
                conflicts += PolicyConflict(
                    PolicyConflictKind.VPN_LOCKDOWN_MAY_BLOCK,
                    PolicyConflictSeverity.WARNING,
                    "If the active VPN uses always-on lockdown, Android blocks traffic outside it. " +
                        "LocalFlow cannot read the lockdown setting, so bypass cannot be guaranteed.",
                )
                return PolicyDimensionAssessment(
                    PolicyExecutionResult.UNSUPPORTED,
                    "Bypass VPN cannot be applied to a VPN LocalFlow does not own; lockdown may additionally block traffic outside it.",
                )
            }
            return PolicyDimensionAssessment(
                PolicyExecutionResult.VERIFICATION_REQUIRED,
                "A third-party VPN is active while LocalFlow VPN is not connected. LocalFlow cannot verify another app's route or change that VPN's policy.",
            )
        }
        if (runtime.profile == null) {
            conflicts += PolicyConflict(
                PolicyConflictKind.VPN_PROFILE_MISSING,
                PolicyConflictSeverity.WARNING,
                "LocalFlow VPN Mode is selected, but no WireGuard tunnel profile is configured.",
            )
            return PolicyDimensionAssessment(
                PolicyExecutionResult.CONFIGURED_ONLY,
                "LocalFlow VPN Mode is selected, but no WireGuard tunnel profile is configured, so the preference is saved only.",
            )
        }
        if (runtime.session == VpnSessionState.BLOCKED_OR_FAILED) {
            conflicts += PolicyConflict(
                PolicyConflictKind.VPN_PLAN_NOT_CURRENT,
                PolicyConflictSeverity.WARNING,
                "LocalFlow VPN is in a blocked/failed state and its interface plan is not active.",
            )
            return PolicyDimensionAssessment(
                PolicyExecutionResult.BLOCKED,
                "LocalFlow VPN is blocked/failed: ${runtime.lastError ?: runtime.lastEvent}. The policy is not applied.",
            )
        }
        if (runtime.session != VpnSessionState.ESTABLISHED) {
            conflicts += PolicyConflict(
                PolicyConflictKind.VPN_NOT_CONNECTED,
                PolicyConflictSeverity.INFO,
                "LocalFlow VPN is not connected. The policy is saved and will be compiled when LocalFlow VPN is established.",
            )
            return PolicyDimensionAssessment(
                PolicyExecutionResult.CONFIGURED_ONLY,
                "LocalFlow VPN is not currently connected (${runtime.sessionLabel}). Connect LocalFlow VPN to apply this policy; the preference is saved only.",
            )
        }

        val plan = context.activePlan
        if (plan == null || !plan.canEstablish || runtime.activePlanFingerprint != plan.fingerprint) {
            conflicts += PolicyConflict(
                PolicyConflictKind.VPN_PLAN_NOT_CURRENT,
                PolicyConflictSeverity.WARNING,
                "The established LocalFlow VPN interface plan does not match the current saved policies.",
            )
            val detail = runtime.lastError?.takeIf { it.isNotBlank() }?.let { " Last apply error: $it" }.orEmpty()
            return PolicyDimensionAssessment(
                PolicyExecutionResult.BLOCKED,
                "The established LocalFlow VPN interface plan does not match the current saved policy, so the policy is not applied.$detail",
            )
        }
        if (packageName == null || packageName.isBlank()) {
            return PolicyDimensionAssessment(
                PolicyExecutionResult.VERIFICATION_REQUIRED,
                "The managed package identity is required to determine interface-plan membership.",
            )
        }
        if (context.ownPackageName != null && packageName == context.ownPackageName) {
            return PolicyDimensionAssessment(
                PolicyExecutionResult.BLOCKED,
                "LocalFlow's own package is always excluded from its VPN tunnel to prevent routing loops.",
            )
        }

        return when (policy) {
            VpnPolicy.DEFAULT -> PolicyDimensionAssessment(
                PolicyExecutionResult.CONFIGURED_ONLY,
                "No explicit per-app VPN exception. Follows the ${plan.tunnelScope.displayName} scope: " +
                    if (plan.routesThroughTunnel(packageName, context.ownPackageName)) {
                        "this app is inside LocalFlow VPN."
                    } else {
                        "this app is outside LocalFlow VPN."
                    },
            )
            VpnPolicy.THROUGH_VPN -> if (plan.routesThroughTunnel(packageName, context.ownPackageName)) {
                val handshake = if (runtime.lastHandshakeEpochMs == null) {
                    " No WireGuard handshake has been observed yet."
                } else {
                    " A WireGuard handshake has been observed."
                }
                PolicyDimensionAssessment(
                    PolicyExecutionResult.ENFORCED,
                    "Included in the established LocalFlow VPN interface plan (${plan.scopeKind.label}, " +
                        "${plan.tunnelScope.displayName}); Android routes this package through the WireGuard tunnel. " +
                        "System-enforced interface membership, not per-app packet capture.$handshake",
                )
            } else {
                PolicyDimensionAssessment(
                    PolicyExecutionResult.BLOCKED,
                    "The established LocalFlow VPN interface plan routes this package outside the tunnel.",
                )
            }
            VpnPolicy.BYPASS_VPN -> if (plan.routesOutsideTunnel(packageName, context.ownPackageName)) {
                if (context.lockdownEnabled == true) {
                    conflicts += PolicyConflict(
                        PolicyConflictKind.VPN_LOCKDOWN_MAY_BLOCK,
                        PolicyConflictSeverity.WARNING,
                        "LocalFlow VPN lockdown blocks non-VPN traffic, so a bypassed app cannot use underlying Wi-Fi/cellular.",
                    )
                    PolicyDimensionAssessment(
                        PolicyExecutionResult.BLOCKED,
                        "LocalFlow VPN lockdown is enabled and blocks non-VPN traffic, so bypass cannot work.",
                    )
                } else {
                    if (context.lockdownEnabled == null) {
                        conflicts += PolicyConflict(
                            PolicyConflictKind.VPN_LOCKDOWN_UNOBSERVABLE,
                            PolicyConflictSeverity.INFO,
                            "Lockdown state is not observable by LocalFlow's engine. If system lockdown is enabled, " +
                                "Android blocks non-VPN traffic for bypassed apps.",
                        )
                    }
                    val lockdownNote = when (context.lockdownEnabled) {
                        false -> "LocalFlow's VPN service reports system lockdown disabled."
                        null -> "System lockdown state is not currently observable by LocalFlow's VPN service."
                        true -> "System lockdown is enabled."
                    }
                    PolicyDimensionAssessment(
                        PolicyExecutionResult.ENFORCED,
                        "Excluded from the established LocalFlow VPN interface plan (${plan.scopeKind.label}, " +
                            "${plan.tunnelScope.displayName}); Android routes this package over underlying networking. " +
                            "LocalFlow cannot pin its underlying Wi-Fi/cellular transport. $lockdownNote",
                    )
                }
            } else {
                PolicyDimensionAssessment(
                    PolicyExecutionResult.BLOCKED,
                    "The established LocalFlow VPN interface plan routes this package through the tunnel instead of bypassing it.",
                )
            }
        }
    }

    /** Worst dimension wins; ENFORCED requires every requested dimension to be enforced. */
    private fun combine(
        network: PolicyExecutionResult,
        vpn: PolicyExecutionResult,
        floor: PolicyExecutionResult? = null,
    ): PolicyExecutionResult {
        val values = listOfNotNull(network, vpn)
        return when {
            values.any { it == PolicyExecutionResult.BLOCKED } -> PolicyExecutionResult.BLOCKED
            floor != null -> floor
            values.any { it == PolicyExecutionResult.VERIFICATION_REQUIRED } -> PolicyExecutionResult.VERIFICATION_REQUIRED
            values.any { it == PolicyExecutionResult.UNSUPPORTED } &&
                values.any { it == PolicyExecutionResult.ENFORCED || it == PolicyExecutionResult.PARTIALLY_SUPPORTED } ->
                PolicyExecutionResult.PARTIALLY_SUPPORTED
            values.any { it == PolicyExecutionResult.UNSUPPORTED } -> PolicyExecutionResult.UNSUPPORTED
            values.any { it == PolicyExecutionResult.PARTIALLY_SUPPORTED } -> PolicyExecutionResult.PARTIALLY_SUPPORTED
            values.all { it == PolicyExecutionResult.ENFORCED } -> PolicyExecutionResult.ENFORCED
            else -> PolicyExecutionResult.CONFIGURED_ONLY
        }
    }

    private fun combinationReason(
        network: PolicyDimensionAssessment,
        vpn: PolicyDimensionAssessment,
    ): String = buildString {
        append("Network: ").append(network.reason)
        append(' ')
        append("VPN: ").append(vpn.reason)
    }

    private fun enforcementCapability(context: PolicyEvaluationContext): String {
        val runtime = context.vpnRuntime
        return when {
            context.operatingMode == OperatingMode.LOCALFLOW_VPN && runtime.engineAvailable -> when {
                runtime.session.isActive && runtime.planIsCurrent(context.activePlan?.fingerprint) ->
                    "LocalFlow owns the established VPN interface plan (WireGuard engine); Android enforces the allowed/disallowed app list. No per-app packet verification and no per-app transport selection."
                runtime.profileConfigured ->
                    "LocalFlow VPN Mode is selected with a WireGuard profile; the VPN is not established, so saved policies are not applied."
                else ->
                    "LocalFlow VPN Mode is selected; configure a WireGuard profile and connect to apply policies."
            }
            context.localFlowVpnAvailable && context.localFlowOwnsActiveVpn ->
                "LocalFlow owns the active VPN, but the tunnel engine is not available in this build."
            context.vpn.vpnTransportObserved || context.vpn.defaultNetworkIsVpn ->
                "A VPN is active but not owned by LocalFlow. LocalFlow can observe it only; it cannot change its routing."
            else -> MONITOR_ENFORCEMENT
        }
    }

    private fun verificationText(context: PolicyEvaluationContext): String {
        val base = if (context.packageState == PackageState.MISSING) {
            "The managed package is unavailable, so no verification is possible."
        } else {
            "LocalFlow cannot observe another application's traffic or route."
        }
        val probe = "LocalFlow's own sockets can be bound to a selected network for diagnostics, but that tests LocalFlow, not the managed app."
        return "$base $probe"
    }
}

/**
 * Mapping between the legacy combined `AppPolicy` values (Room schema v1, bundle schema v1) and
 * the two independent dimensions.
 *
 * Interpretation of the legacy values, chosen conservatively and documented in
 * docs/adr/0009-independent-app-policy-dimensions.md:
 * - `THROUGH_VPN` meant "keep the app on the VPN" → SYSTEM_DEFAULT + THROUGH_VPN.
 * - `WI_FI_ONLY` was labelled "WI-FI ONLY (BYPASS VPN)" and explained as "keep the app on the local
 *   network and bypass a VPN" → WIFI_ONLY + BYPASS_VPN. The bypass was explicit in the old label,
 *   not inferred from the transport choice.
 * - `DEFAULT` meant "leave the app on normal routing" → SYSTEM_DEFAULT + DEFAULT.
 */
object LegacyAppPolicyMapping {
    data class Legacy(val network: NetworkPolicy, val vpn: VpnPolicy)

    fun fromLegacy(value: String?): Legacy = when (value?.trim()?.uppercase(Locale.US)) {
        "THROUGH_VPN" -> Legacy(NetworkPolicy.SYSTEM_DEFAULT, VpnPolicy.THROUGH_VPN)
        "WI_FI_ONLY", "WI-FI_ONLY" -> Legacy(NetworkPolicy.WIFI_ONLY, VpnPolicy.BYPASS_VPN)
        else -> Legacy(NetworkPolicy.SYSTEM_DEFAULT, VpnPolicy.DEFAULT)
    }

    /**
     * Best-effort projection written to the shared bundle's legacy `policy` field so the Windows
     * application still reads something meaningful. Android decoders prefer the explicit
     * `networkPolicy`/`vpnPolicy` fields, so the projection never loses information on Android.
     */
    fun toLegacyProjection(network: NetworkPolicy, vpn: VpnPolicy): String = when {
        vpn == VpnPolicy.THROUGH_VPN -> "THROUGH_VPN"
        network == NetworkPolicy.WIFI_ONLY && vpn == VpnPolicy.BYPASS_VPN -> "WI_FI_ONLY"
        else -> "DEFAULT"
    }
}
