package com.localflow.android.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
enum class OperatingMode {
    @SerialName("MONITOR") MONITOR,
    @SerialName("LOCALFLOW_VPN") LOCALFLOW_VPN;

    val displayName: String
        get() = when (this) {
            MONITOR -> "Monitor Mode"
            LOCALFLOW_VPN -> "LocalFlow VPN Mode"
        }

    val badge: String
        get() = when (this) {
            MONITOR -> "MONITOR MODE"
            LOCALFLOW_VPN -> "LOCALFLOW VPN MODE"
        }

    companion object {
        fun fromWire(value: String?): OperatingMode? = entries.firstOrNull {
            it.name == value || (value == "LOCALFLOW_VPN" && it == LOCALFLOW_VPN)
        }
    }
}

@Serializable
enum class TunnelScope {
    @SerialName("ALL_EXCEPT_WI_FI_ONLY") ALL_EXCEPT_WI_FI_ONLY,
    @SerialName("ONLY_THROUGH_VPN") ONLY_THROUGH_VPN;

    val displayName: String
        get() = when (this) {
            ALL_EXCEPT_WI_FI_ONLY -> "All apps except WI-FI ONLY"
            ONLY_THROUGH_VPN -> "Only THROUGH VPN apps"
        }
}

@Serializable
enum class IpPolicy {
    @SerialName("BYPASS_VPN") BYPASS_VPN,
    @SerialName("THROUGH_VPN") THROUGH_VPN;

    val badge: String
        get() = when (this) {
            BYPASS_VPN -> "BYPASS VPN"
            THROUGH_VPN -> "THROUGH VPN · PLANNED"
        }

    val title: String
        get() = when (this) {
            BYPASS_VPN -> "Bypass VPN — keep this host on the physical network (BYPASS_VPN)"
            THROUGH_VPN -> "Through VPN — planned, not enforced by LocalFlow (THROUGH_VPN)"
        }

    val explanation: String
        get() = when (this) {
            BYPASS_VPN -> "In LocalFlow VPN Mode on Android 13+, excluded from LocalFlow's own tunnel. Never overrides a third-party VPN."
            THROUGH_VPN -> "Saved and shown as PLANNED. No route or tunnel change."
        }
}

@Serializable
enum class AppPolicy {
    @SerialName("THROUGH_VPN") THROUGH_VPN,
    @SerialName("WI-FI_ONLY") WI_FI_ONLY,
    @SerialName("DEFAULT") DEFAULT;

    /** Exact product terminology. */
    val displayName: String
        get() = when (this) {
            THROUGH_VPN -> "THROUGH VPN"
            WI_FI_ONLY -> "WI-FI ONLY (BYPASS VPN)"
            DEFAULT -> "DEFAULT"
        }

    val shortBadge: String
        get() = when (this) {
            THROUGH_VPN -> "THROUGH VPN"
            WI_FI_ONLY -> "WI-FI ONLY (BYPASS)"
            DEFAULT -> "DEFAULT"
        }

    val explanation: String
        get() = when (this) {
            THROUGH_VPN -> "Keep the app on the active VPN. In Monitor Mode this is a saved preference only."
            WI_FI_ONLY -> "Keep the app on the local network and bypass a VPN. In Monitor Mode this is a saved preference only."
            DEFAULT -> "Leave the app on the system's normal routing. In Monitor Mode this is a saved preference only."
        }
}

enum class RuleStatus(val wire: String) {
    DISABLED("DISABLED"),
    CONFIGURED("CONFIGURED"),
    ROUTE_APPLIED("ROUTE_APPLIED"),
    ROUTE_VERIFIED("ROUTE_VERIFIED"),
    CONNECTIVITY_VERIFIED("CONNECTIVITY_VERIFIED"),
    BLOCKED_OR_FAILED("BLOCKED_OR_FAILED"),
    PLANNED("PLANNED");

    companion object {
        fun fromWire(value: String?): RuleStatus? = entries.firstOrNull { it.wire == value }
    }
}

enum class PackageState(val label: String) {
    OK("Approved baseline matches"),
    CHANGED("Updated since approval — review required"),
    MISSING("Not installed"),
}

@Serializable
enum class DiagnosticOutcome(val wire: String, val label: String) {
    CONNECTIVITY_VERIFIED("CONNECTIVITY_VERIFIED", "CONNECTIVITY_VERIFIED"),
    BLOCKED_OR_FAILED("BLOCKED_OR_FAILED", "BLOCKED_OR_FAILED"),
    ROUTE_APPLIED("ROUTE_APPLIED", "ROUTE_APPLIED"),
    CONFIGURED("CONFIGURED", "CONFIGURED");

    companion object {
        fun fromWire(value: String?): DiagnosticOutcome? = entries.firstOrNull { it.wire == value }
    }
}

@Serializable
enum class DiagnosticPathKind(val label: String) {
    NETWORK_BOUND("Network-bound socket"),
    SYSTEM_DEFAULT("Unbound system default"),
}

@Serializable
enum class TcpPhase(val label: String) {
    NONE("none"),
    BIND("bind"),
    CONNECT("connect"),
}

@Serializable
enum class FailureKind(val token: String) {
    TIMEOUT("timeout"),
    REFUSED("refused"),
    UNREACHABLE("unreachable"),
    NETWORK_DOWN("network_down"),
    NETWORK_UNAVAILABLE("network_unavailable"),
    PERMISSION_DENIED("permission_denied"),
    BIND_FAILED("bind_failed"),
    DNS_FAILURE("dns_failure"),
    RESET("reset"),
    OTHER("other"),
}

@Serializable
enum class FailureLayer(val token: String, val label: String) {
    NONE("", "None"),
    ROUTE("route", "LocalFlow rule / tunnel path"),
    LOCAL_FILTER("local_filter", "Active VPN, lockdown or platform restriction — outside LocalFlow"),
    LOCALFLOW_TUNNEL("localflow_tunnel", "LocalFlow VPN tunnel / upstream"),
    PROBE_BIND("probe_bind", "LocalFlow probe / network binding"),
    NETWORK("network", "Network route / link"),
    DESTINATION("destination", "Destination device or port");

    val isPlatformAttribution: Boolean
        get() = this == LOCAL_FILTER || this == PROBE_BIND || this == LOCALFLOW_TUNNEL || this == ROUTE
}

@Serializable
enum class VpnOwnerCategory(val label: String) {
    NONE("No VPN transport observed"),
    LOCALFLOW("LocalFlow"),
    THIRD_PARTY_OR_UNKNOWN("Not exposed to ordinary apps"),
}

enum class NetworkTransport(val label: String, val rank: Int) {
    WIFI("Wi-Fi", 1),
    ETHERNET("Ethernet", 2),
    USB("USB", 3),
    CELLULAR("Cellular", 4),
    BLUETOOTH("Bluetooth", 6),
    SATELLITE("Satellite", 7),
    WIFI_AWARE("Wi-Fi Aware", 8),
    LOWPAN("Lowpan", 9),
    THREAD("Thread", 10),
    WIFI_P2P("Wi-Fi P2P", 11),
    VPN("VPN network", 0),
    OTHER("Other network", 20),
}

enum class ReconcileTrigger(val reason: String) {
    STARTUP("startup"),
    MANUAL_REFRESH("manual refresh"),
    NETWORK_CHANGED("network changed"),
    VPN_RUNTIME_CHANGED("VPN runtime changed"),
    SETTINGS_CHANGED("settings changed"),
    RULE_CHANGED("IP rule changed"),
    APP_POLICY_CHANGED("app policy changed"),
    PACKAGE_CATALOG_CHANGED("package catalog changed"),
    POLICY_APPLY_FAILED("policy apply failed"),
    PERIODIC_FOREGROUND("periodic foreground check"),
    PERIODIC_WORKER("periodic background check"),
    MANUAL_REAPPLY("manual reapply"),
    MANUAL_VERIFICATION("manual verification"),
    RESUME("app resumed"),
}

enum class UiMessageKind { INFO, SUCCESS, WARNING, ERROR }
