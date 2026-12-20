package com.localflow.android.model

/** Whether the active LocalFlow VPN interface plan uses an allowed-app or disallowed-app list. */
enum class VpnAppScopeKind(val label: String) {
    DISALLOWED("Disallowed-app list"),
    ALLOWED("Allowed-app list"),
}

/** One compiled per-app interface plan. Never contains secrets or runtime verification claims. */
data class VpnPolicyPlan(
    val tunnelScope: TunnelScope,
    val scopeKind: VpnAppScopeKind,
    /** Exact package list handed to Android's VpnService.Builder (never both lists). */
    val explicitPackages: List<String>,
    /** Installed policy apps that the plan routes through LocalFlow VPN. */
    val tunneledPackages: List<String>,
    /** Installed policy apps that the plan routes outside LocalFlow VPN. */
    val bypassedPackages: List<String>,
    /** Installed policy apps with VpnPolicy.DEFAULT (their behavior follows the scope). */
    val defaultPackages: List<String>,
    /** Policy apps whose package is not installed or not visible under package visibility rules. */
    val missingPackages: List<String>,
    val warnings: List<String> = emptyList(),
    /** Non-null when the plan must not be established (fail-safe). */
    val fatalReason: String? = null,
    val fingerprint: String = "",
) {
    val canEstablish: Boolean get() = fatalReason == null

    /** True when Android's interface plan will route [packageName] through LocalFlow's TUN. */
    fun routesThroughTunnel(packageName: String, ownPackageName: String? = null): Boolean {
        if (ownPackageName != null && packageName == ownPackageName) return false
        return when (scopeKind) {
            VpnAppScopeKind.DISALLOWED -> packageName !in explicitPackages
            VpnAppScopeKind.ALLOWED -> packageName in explicitPackages
        }
    }

    /** True when Android's interface plan excludes [packageName] from LocalFlow's TUN. */
    fun routesOutsideTunnel(packageName: String, ownPackageName: String? = null): Boolean =
        !routesThroughTunnel(packageName, ownPackageName)

    val explicitListLabel: String
        get() = if (explicitPackages.isEmpty()) "none" else explicitPackages.joinToString(", ")
}

/** Observed state of LocalFlow's own WireGuard-backed VPN session. Runtime-only, never persisted. */
enum class VpnSessionState(val label: String) {
    DISCONNECTED("Disconnected"),
    CONNECTING("Connecting"),
    ESTABLISHED("Interface established"),
    REBUILDING("Re-establishing interface"),
    BLOCKED_OR_FAILED("Blocked / failed");

    val isActive: Boolean get() = this == ESTABLISHED || this == REBUILDING
}

/** Non-secret summary of the imported WireGuard profile shown in the UI and logs. */
data class VpnProfileSummary(
    val endpointHost: String,
    val endpointPort: Int,
    val interfaceAddressCount: Int,
    val dnsServerCount: Int,
    val mtu: Int,
    val peerCount: Int,
    val ipv4DefaultRoute: Boolean,
    val ipv6DefaultRoute: Boolean,
    val importedAtEpochMs: Long = 0L,
) {
    val endpointLabel: String get() = "$endpointHost:$endpointPort"
    val addressFamilyLabel: String
        get() = when {
            ipv4DefaultRoute && ipv6DefaultRoute -> "IPv4 + IPv6 full tunnel"
            ipv4DefaultRoute -> "IPv4 full tunnel · IPv6 blocked for tunneled apps"
            else -> "No full IPv4 tunnel"
        }
    val dnsLabel: String get() = if (dnsServerCount == 0) "No DNS pushed by profile" else "$dnsServerCount DNS server(s)"
    val mtuLabel: String get() = "$mtu bytes MTU"
}

/**
 * Runtime snapshot of LocalFlow's VPN engine. This is deliberately not persisted and is never
 * exported: every value is derived from the live engine/session.
 */
data class VpnRuntimeSnapshot(
    /** True when the build contains a real VPN engine and profile storage. */
    val engineAvailable: Boolean = false,
    val session: VpnSessionState = VpnSessionState.DISCONNECTED,
    val profile: VpnProfileSummary? = null,
    val tunnelScope: TunnelScope = TunnelScope.ALL_EXCEPT_WI_FI_ONLY,
    /** Monotonic revision incremented whenever an interface plan is actually established. */
    val activePlanRevision: Long = 0L,
    val activePlanFingerprint: String? = null,
    val activePlanScope: VpnAppScopeKind? = null,
    val activePlanExplicitPackages: List<String> = emptyList(),
    val activePlanExplicitPackagesTruncated: Boolean = false,
    val activePlanSummary: String? = null,
    /** Epoch millis of the latest WireGuard handshake observed in engine statistics. */
    val lastHandshakeEpochMs: Long? = null,
    val receivedBytes: Long = 0L,
    val transmittedBytes: Long = 0L,
    val lastError: String? = null,
    val lastEvent: String = "",
    val updatedAtEpochMs: Long = 0L,
    val wireGuardVersion: String? = null,
    /**
     * System always-on/lockdown flags as reported by the WireGuard backend's VpnService while
     * LocalFlow's own VPN is running. null means not observable (not connected, or query failed);
     * LocalFlow never guesses this value from another VPN.
     */
    val lockdownEnabled: Boolean? = null,
    val alwaysOn: Boolean? = null,
    val lockdownStateObservable: Boolean = false,
) {
    val profileConfigured: Boolean get() = profile != null
    val ownsActiveVpn: Boolean get() = session.isActive

    /** True only when the active established plan corresponds to the current compiled plan. */
    fun planIsCurrent(currentFingerprint: String?): Boolean =
        session == VpnSessionState.ESTABLISHED &&
            currentFingerprint != null &&
            activePlanFingerprint == currentFingerprint

    val sessionLabel: String
        get() = when (session) {
            VpnSessionState.DISCONNECTED -> if (profileConfigured) "Disconnected" else "Not configured"
            VpnSessionState.CONNECTING -> "Connecting…"
            VpnSessionState.ESTABLISHED -> "Interface established"
            VpnSessionState.REBUILDING -> "Re-establishing interface…"
            VpnSessionState.BLOCKED_OR_FAILED -> "Blocked / failed"
        }

    val upstreamLabel: String
        get() = when {
            profile == null -> "Not configured"
            !session.isActive -> "Not connected"
            lastHandshakeEpochMs != null -> "WireGuard handshake observed"
            else -> "No handshake observed yet"
        }

    val trafficLabel: String
        get() = if (!session.isActive) "—" else "$transmittedBytes tx · $receivedBytes rx bytes"

    val planLabel: String
        get() = when {
            !session.isActive -> "No active plan"
            activePlanSummary != null -> "Revision $activePlanRevision · $activePlanSummary"
            else -> "Revision $activePlanRevision"
        }

    val lockdownLabel: String
        get() = when (lockdownEnabled) {
            true -> "System lockdown enabled (reported by LocalFlow's VPN service)"
            false -> "System lockdown disabled (reported by LocalFlow's VPN service)"
            null -> if (lockdownStateObservable) "Lockdown state unavailable" else "Lockdown state not observable while disconnected"
        }

    val alwaysOnLabel: String
        get() = when (alwaysOn) {
            true -> "Always-on VPN configured for this service"
            false -> "Not always-on"
            null -> "Always-on state not observable"
        }
}
