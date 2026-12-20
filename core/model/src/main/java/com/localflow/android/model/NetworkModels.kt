package com.localflow.android.model

import com.localflow.android.common.TimeFormatter

data class NetworkCapabilitiesModel(
    val internet: Boolean = false,
    val validated: Boolean = false,
    val notMetered: Boolean = false,
    val notRoaming: Boolean = false,
    val notSuspended: Boolean = false,
    val foreground: Boolean = false,
    val localNetwork: Boolean = false,
    val vpn: Boolean = false,
    val notRestricted: Boolean = false,
    val trusted: Boolean = false,
) {
    fun labels(): List<String> = buildList {
        if (internet) add("INTERNET")
        if (validated) add("VALIDATED")
        add(if (notMetered) "NOT_METERED" else "METERED")
        if (notRoaming) add("NOT_ROAMING")
        if (vpn) add("VPN")
        if (localNetwork) add("LOCAL_NETWORK")
        if (notSuspended) add("NOT_SUSPENDED")
        if (foreground) add("FOREGROUND")
    }
}

data class NetworkRoute(
    val destination: String,
    val gateway: String? = null,
    val interfaceName: String? = null,
    val isDefault: Boolean = false,
)

data class WifiLinkInfo(
    val linkSpeedMbps: Int? = null,
    val frequencyMhz: Int? = null,
    val rssiDbm: Int? = null,
    val standardLabel: String? = null,
    val rxLinkSpeedMbps: Int? = null,
    val txLinkSpeedMbps: Int? = null,
)

/**
 * One observed Android network. [runtimeKey] is an ephemeral in-memory key used to look up the live
 * `Network` handle for diagnostics. It is never persisted and is not meaningful across snapshots.
 */
data class ObservedNetwork(
    val runtimeKey: String,
    val transport: NetworkTransport,
    val transports: List<NetworkTransport>,
    val label: String,
    val isDefault: Boolean,
    val isVpn: Boolean,
    val capabilities: NetworkCapabilitiesModel,
    val interfaceName: String? = null,
    val ipv4Addresses: List<String> = emptyList(),
    val ipv6Addresses: List<String> = emptyList(),
    val routes: List<NetworkRoute> = emptyList(),
    val dnsServers: List<String> = emptyList(),
    val domains: String? = null,
    val mtu: Int? = null,
    val privateDnsActive: Boolean = false,
    val privateDnsServerName: String? = null,
    val httpProxy: String? = null,
    val dhcpServerAddress: String? = null,
    val wifi: WifiLinkInfo? = null,
    val observedAtEpochMs: Long = 0L,
) {
    val defaultGateway: String?
        get() = routes.firstOrNull { it.isDefault && !it.gateway.isNullOrBlank() }?.gateway

    val primaryIpv4: String
        get() = ipv4Addresses.firstOrNull()?.substringBefore('/') ?: "Not reported"

    val interfaceLabel: String
        get() = interfaceName?.takeIf { it.isNotBlank() } ?: "Not reported"

    val gatewayLabel: String
        get() = defaultGateway ?: "Not reported by Android"

    val routeCount: Int
        get() = routes.size

    val privateDnsLabel: String
        get() = when {
            privateDnsActive && !privateDnsServerName.isNullOrBlank() -> "Strict: $privateDnsServerName"
            privateDnsActive -> "Automatic (strict private DNS)"
            else -> "Off / Unknown"
        }

    val mtuLabel: String
        get() = mtu?.takeIf { it > 0 }?.let { "$it bytes" } ?: "System default"

    val proxyLabel: String
        get() = httpProxy?.takeIf { it.isNotBlank() } ?: "None"

    val dnsLabel: String
        get() = if (dnsServers.isEmpty()) "None reported" else dnsServers.joinToString(", ")

    val ipv4Label: String
        get() = if (ipv4Addresses.isEmpty()) "None reported" else ipv4Addresses.joinToString(", ")

    val ipv6Label: String
        get() = if (ipv6Addresses.isEmpty()) "None reported" else ipv6Addresses.joinToString(", ")

    val selectorLabel: String
        get() = buildString {
            append(label)
            if (!interfaceName.isNullOrBlank()) append(" · ").append(interfaceName)
            val ip = ipv4Addresses.firstOrNull()
            if (ip != null) append(" · ").append(ip.substringBefore('/'))
        }
}

data class NetworkSnapshot(
    val observedAtEpochMs: Long = 0L,
    val networks: List<ObservedNetwork> = emptyList(),
    val defaultNetworkKey: String? = null,
    val error: String? = null,
    val isObserved: Boolean = false,
) {
    val defaultNetwork: ObservedNetwork?
        get() = defaultNetworkKey?.let { key -> networks.firstOrNull { it.runtimeKey == key } }

    val nonVpnNetworks: List<ObservedNetwork>
        get() = networks.filter { !it.isVpn }.sortedWith(
            compareByDescending<ObservedNetwork> { it.isDefault }
                .thenBy { it.transport.rank }
                .thenBy { it.interfaceName ?: "" }
                .thenBy { it.label },
        )

    val vpnNetworks: List<ObservedNetwork>
        get() = networks.filter { it.isVpn }.sortedBy { it.interfaceName ?: it.label }

    /** Best non-VPN network: default network if it is non-VPN, otherwise the highest-ranked non-VPN network. */
    val primaryPhysicalNetwork: ObservedNetwork?
        get() = nonVpnNetworks.firstOrNull()

    val isReady: Boolean
        get() = isObserved && error == null

    fun observedLabel(): String = if (observedAtEpochMs > 0) {
        "Last successful network observation: ${TimeFormatter.formatTimeOfDay(observedAtEpochMs)}"
    } else {
        "Waiting for first network observation…"
    }
}

data class VpnObservation(
    val vpnTransportObserved: Boolean = false,
    val defaultNetworkIsVpn: Boolean = false,
    val vpnNetworkCount: Int = 0,
    val owner: VpnOwnerCategory = VpnOwnerCategory.NONE,
    val observedAtEpochMs: Long = 0L,
    val summary: String = "No active VPN network detected through Android network capabilities. This does not prove no VPN is installed.",
) {
    val isThirdPartyVpnObserved: Boolean
        get() = vpnTransportObserved && owner != VpnOwnerCategory.LOCALFLOW

    val defaultTransportLabel: String
        get() = if (defaultNetworkIsVpn) "VPN network" else "No VPN transport on default network"

    val limitations: List<String>
        get() = LIMITATIONS

    companion object {
        val LIMITATIONS: List<String> = listOf(
            "Android reports whether a network uses the VPN transport, but does not expose a third-party VPN's provider, owning app, route table, split-tunnel app list, or kill-switch state to ordinary apps.",
            "Not observing a VPN transport is not proof that no VPN is installed or connected for other apps; OEMs and platform restrictions can limit visibility.",
            "Android allows only one active VPN connection per user profile. Connecting LocalFlow VPN replaces an existing VPN through the system consent dialog; LocalFlow never silently stops another VPN.",
            "LocalFlow observes its own WireGuard-backed VPN session state. For any other VPN, Android does not expose the provider identity, route table, split-tunnel app list, or kill-switch state, so it is shown as 'VPN detected — provider unknown.'",
            "An installed VPN application is not evidence that its VPN is connected. LocalFlow never identifies a provider from package names or interface names.",
        )
    }
}

object VpnObservationClassifier {
    fun classify(
        snapshot: NetworkSnapshot,
        localFlowVpnActive: Boolean = false,
        observedAtEpochMs: Long = snapshot.observedAtEpochMs,
    ): VpnObservation {
        val vpnNetworks = snapshot.networks.filter { it.isVpn }
        val defaultIsVpn = snapshot.defaultNetwork?.isVpn == true
        val observed = vpnNetworks.isNotEmpty() || defaultIsVpn
        val owner = when {
            !observed -> VpnOwnerCategory.NONE
            localFlowVpnActive -> VpnOwnerCategory.LOCALFLOW
            else -> VpnOwnerCategory.THIRD_PARTY_OR_UNKNOWN
        }
        val summary = when {
            !observed -> "No active VPN network detected through Android network capabilities. This does not prove no VPN is installed."
            owner == VpnOwnerCategory.LOCALFLOW -> "LocalFlow VPN is active — LocalFlow owns the device's VPN connection."
            defaultIsVpn -> "VPN detected — provider unknown. Active VPN network: 1 · LocalFlow VPN: not connected. " +
                "Android exposes the VPN transport but not the provider; LocalFlow cannot change its routing."
            else -> "VPN detected — provider unknown. VPN transport observed on ${vpnNetworks.size} network(s) that is not the " +
                "current default network. Android does not expose the provider, and LocalFlow cannot change its routing."
        }
        return VpnObservation(
            vpnTransportObserved = observed,
            defaultNetworkIsVpn = defaultIsVpn,
            vpnNetworkCount = if (vpnNetworks.isEmpty() && defaultIsVpn) 1 else vpnNetworks.size,
            owner = owner,
            observedAtEpochMs = observedAtEpochMs,
            summary = summary,
        )
    }
}
