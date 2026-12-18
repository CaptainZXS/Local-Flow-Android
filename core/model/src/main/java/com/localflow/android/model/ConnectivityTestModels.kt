package com.localflow.android.model

import com.localflow.android.common.Limits
import com.localflow.android.common.TimeFormatter
import kotlinx.serialization.Serializable

/** Real stages emitted by the server connectivity tester as they begin. */
enum class ConnectivityTestPhase(val label: String) {
    CHECKING_NETWORK("Checking network..."),
    RESOLVING_SERVER("Resolving server..."),
    TESTING_CONNECTION("Testing connection..."),
    CHECKING_WIFI_REACHABILITY("Checking Wi-Fi reachability..."),
    PREPARING_RESULTS("Preparing results..."),
}

data class ServerConnectivityRequest(
    val host: String,
    val port: Int,
    val timeoutMs: Int = Limits.DEFAULT_DIAGNOSTIC_TIMEOUT_MS,
)

data class ServerTestProgress(
    val phase: ConnectivityTestPhase,
    val detail: String? = null,
    val completedPath: PathProbeResult? = null,
)

@Serializable
data class PathProbeResult(
    val pathId: String,
    val label: String,
    val boundToNetwork: Boolean,
    val networkLabel: String? = null,
    val interfaceName: String? = null,
    val available: Boolean = true,
    val attempted: Boolean = false,
    val resolvedAddress: String? = null,
    val dnsFailure: Boolean = false,
    val success: Boolean = false,
    val durationMs: Long? = null,
    val localAddress: String? = null,
    val failureKind: FailureKind? = null,
    val errorMessage: String? = null,
    val rawDetail: String? = null,
    val notes: List<String> = emptyList(),
) {
    val statusText: String
        get() = when {
            !available -> "Not available"
            !attempted -> "Not tested"
            success -> "Connected"
            else -> DiagnosticsEvaluator.friendlyKindLabel(failureKind ?: FailureKind.OTHER)
        }
}

@Serializable
enum class ServerConnectivityOutcome(val wire: String) {
    WIFI_REACHABLE("WIFI_REACHABLE"),
    DEFAULT_NETWORK_REACHABLE("DEFAULT_NETWORK_REACHABLE"),
    OTHER_NETWORK_REACHABLE("OTHER_NETWORK_REACHABLE"),
    UNREACHABLE("UNREACHABLE"),
    VPN_DETECTED_LOCAL_UNAVAILABLE("VPN_DETECTED_LOCAL_UNAVAILABLE"),
    INCOMPLETE("INCOMPLETE"),
}

@Serializable
data class ServerConnectivityReport(
    val id: String,
    val checkedAtEpochMs: Long,
    val host: String,
    val port: Int,
    val hostKind: HostKind = HostKind.IPV4,
    val resolvedAddresses: List<String> = emptyList(),
    val hostnameWasResolved: Boolean = false,
    val vpnObserved: Boolean = false,
    val defaultNetworkIsVpn: Boolean = false,
    val defaultNetworkLabel: String = "Not reported",
    val wifiConnected: Boolean = false,
    val defaultPath: PathProbeResult,
    val wifiPath: PathProbeResult? = null,
    val otherPaths: List<PathProbeResult> = emptyList(),
    val outcome: ServerConnectivityOutcome,
    val headline: String,
    val explanation: String,
    val troubleshooting: List<String> = emptyList(),
    val warnings: List<String> = emptyList(),
    val durationMs: Long? = null,
) {
    val endpointLabel: String get() = "$host:$port"
    val checkedAtLabel: String get() = TimeFormatter.formatDateTime(checkedAtEpochMs)
    val wifiReachable: Boolean get() = wifiPath?.success == true
    val anyReachable: Boolean get() = successPath != null
    val successPath: PathProbeResult?
        get() = when {
            wifiPath?.success == true -> wifiPath
            defaultPath.success -> defaultPath
            else -> otherPaths.firstOrNull { it.success }
        }
    val primaryFailurePath: PathProbeResult?
        get() = when {
            defaultPath.attempted && !defaultPath.success -> defaultPath
            wifiPath?.attempted == true && wifiPath.success.not() -> wifiPath
            else -> otherPaths.firstOrNull { it.attempted && !it.success }
        }
    val allPaths: List<PathProbeResult>
        get() = buildList {
            add(defaultPath)
            if (wifiPath != null) add(wifiPath)
            addAll(otherPaths)
        }
}

/**
 * Pure evaluator that turns real path probe observations into one honest onboarding result.
 * It never promotes an unattempted or failed path to a success result.
 */
object ServerConnectivityEvaluator {
    const val ROUTING_CAVEAT =
        "A successful TCP connection proves only that LocalFlow could reach that host and port through that network at that time. " +
            "It does not prove which network another application uses."

    fun evaluate(
        request: ServerConnectivityRequest,
        defaultPath: PathProbeResult,
        wifiPath: PathProbeResult?,
        otherPaths: List<PathProbeResult>,
        vpnObserved: Boolean,
        defaultNetworkIsVpn: Boolean,
        defaultNetworkLabel: String,
        wifiConnected: Boolean,
        resolvedAddresses: List<String>,
        hostnameWasResolved: Boolean,
        totalDurationMs: Long? = null,
    ): ServerConnectivityReport {
        val warnings = buildList {
            add(ROUTING_CAVEAT)
            if (vpnObserved) {
                add(
                    "A VPN transport is active. Android does not expose the VPN provider, its route table, " +
                        "or its split-tunnel app list to LocalFlow, and LocalFlow does not modify another VPN's routing.",
                )
            }
            if (defaultNetworkIsVpn) {
                add("The system default network is a VPN network. A default-path connection may have used that VPN.")
            }
        }
        val wifiSuccess = wifiPath?.success == true
        val defaultSuccess = defaultPath.success
        val otherSuccess = otherPaths.firstOrNull { it.success }
        val anyAttempted = defaultPath.attempted ||
            wifiPath?.attempted == true ||
            otherPaths.any { it.attempted }

        val outcome: ServerConnectivityOutcome
        val headline: String
        val explanation: String
        val troubleshooting: MutableList<String>

        when {
            wifiSuccess -> {
                outcome = ServerConnectivityOutcome.WIFI_REACHABLE
                headline = "Wi-Fi connection successful"
                val duration = wifiPath!!.durationMs?.let { " in $it ms" }.orEmpty()
                explanation = "LocalFlow successfully connected to your server through the available Wi-Fi network$duration. " +
                    "This verifies LocalFlow's connection through Wi-Fi; it does not prove that your sharing application " +
                    "uses Wi-Fi instead of a VPN."
                troubleshooting = mutableListOf()
            }
            defaultSuccess -> {
                outcome = ServerConnectivityOutcome.DEFAULT_NETWORK_REACHABLE
                headline = "Server reachable through the default network"
                val duration = defaultPath.durationMs?.let { " in $it ms" }.orEmpty()
                val networkNote = if (defaultNetworkIsVpn) {
                    " The default network is a VPN network, so this result may reflect the VPN path rather than Wi-Fi."
                } else {
                    ""
                }
                explanation = "LocalFlow connected to ${request.host}:${request.port} through Android's default network" +
                    "$duration$networkNote Wi-Fi-specific connectivity could not be confirmed. ${wifiReason(wifiPath, wifiConnected)} " +
                    "This does not prove how your sharing application is routed."
                troubleshooting = mutableListOf(
                    "To confirm Wi-Fi reachability, connect to the same Wi-Fi network as the server and run the test again.",
                    "Check that the server is listening on the local Wi-Fi/LAN interface, not only on another network.",
                )
            }
            otherSuccess != null -> {
                outcome = ServerConnectivityOutcome.OTHER_NETWORK_REACHABLE
                headline = "Server reachable through ${otherSuccess.label}"
                explanation = "LocalFlow connected to ${request.host}:${request.port} through the ${otherSuccess.label} network, " +
                    "but Wi-Fi-specific and default-network connectivity were not both confirmed. ${wifiReason(wifiPath, wifiConnected)} " +
                    "This does not prove how your sharing application is routed."
                troubleshooting = mutableListOf(
                    "Connect the device and server to the same Wi-Fi network and run the test again to verify Wi-Fi reachability.",
                )
            }
            !anyAttempted -> {
                outcome = ServerConnectivityOutcome.INCOMPLETE
                headline = "Connection test could not be completed"
                val reasons = buildList {
                    if (!defaultPath.attempted) {
                        add(
                            if (!defaultPath.available) {
                                if (defaultPath.notes.isNotEmpty()) defaultPath.notes.joinToString(" ")
                                else "Android reported no usable default network, so the default path was not tested."
                            } else {
                                "The default network path was not tested."
                            },
                        )
                    }
                    if (wifiPath == null) {
                        add("Wi-Fi is not connected, so no Wi-Fi-bound test was possible.")
                    } else if (!wifiPath.attempted) {
                        add(wifiPath.notes.joinToString(" ").ifBlank { "The Wi-Fi path was not tested." })
                    }
                    otherPaths.filter { !it.attempted }.forEach { path ->
                        if (path.notes.isNotEmpty()) add(path.notes.joinToString(" "))
                    }
                }
                explanation = if (reasons.isEmpty()) {
                    "LocalFlow did not receive any testable network path. Check that Wi-Fi or another network is connected and try again."
                } else {
                    reasons.distinct().joinToString(" ")
                }
                troubleshooting = mutableListOf(
                    "Connect to Wi-Fi or another network, then run the test again.",
                    "If Android denied network access to LocalFlow, check the app's network permissions.",
                )
            }
            vpnObserved -> {
                outcome = ServerConnectivityOutcome.VPN_DETECTED_LOCAL_UNAVAILABLE
                headline = "VPN detected, but the local server was not reachable"
                val failed = primaryFailedPath(defaultPath, wifiPath, otherPaths)
                val failureText = failed?.let { pathFailureSentence(it, request) } ?: "No connection attempt succeeded."
                explanation = "A VPN transport is active" +
                    (if (defaultNetworkIsVpn) " and is the system default network" else "") +
                    ", and LocalFlow could not connect to ${request.host}:${request.port}. $failureText " +
                    "Some VPN configurations block local network access. Check your VPN application's own LAN access " +
                    "or split-tunneling settings; LocalFlow cannot change another VPN application's settings."
                troubleshooting = buildList {
                    addAll(failureTroubleshooting(failed?.failureKind, request))
                    add("Open your VPN app and check its LAN access or split-tunneling settings for local network traffic.")
                    add("Try reconnecting the VPN or turning it off temporarily, then run the test again.")
                }.distinct().toMutableList()
            }
            else -> {
                outcome = ServerConnectivityOutcome.UNREACHABLE
                headline = "LocalFlow could not connect to your server"
                val failed = primaryFailedPath(defaultPath, wifiPath, otherPaths)
                val failureText = failed?.let { pathFailureSentence(it, request) } ?: "No connection attempt succeeded."
                val otherFailures = buildList {
                    if (wifiPath?.attempted == true && !wifiPath.success && failed?.pathId != wifiPath.pathId) {
                        add("Wi-Fi test: ${pathFailureSentence(wifiPath, request)}")
                    }
                    if (defaultPath.attempted && !defaultPath.success && failed?.pathId != defaultPath.pathId) {
                        add("Default network test: ${pathFailureSentence(defaultPath, request)}")
                    }
                    otherPaths.filter { it.attempted && !it.success && it.pathId != failed?.pathId }.forEach { path ->
                        add("${path.label} test: ${pathFailureSentence(path, request)}")
                    }
                }
                explanation = failureText + if (otherFailures.isNotEmpty()) " " + otherFailures.joinToString(" ") else ""
                troubleshooting = failureTroubleshooting(failed?.failureKind, request).toMutableList()
            }
        }

        val hostKind = (ServerHostValidator.validate(request.host) as? HostValidation.Valid)?.kind ?: HostKind.HOSTNAME
        return ServerConnectivityReport(
            id = com.localflow.android.common.RuleIds.newId(),
            checkedAtEpochMs = System.currentTimeMillis(),
            host = request.host,
            port = request.port,
            hostKind = hostKind,
            resolvedAddresses = resolvedAddresses.distinct(),
            hostnameWasResolved = hostnameWasResolved,
            vpnObserved = vpnObserved,
            defaultNetworkIsVpn = defaultNetworkIsVpn,
            defaultNetworkLabel = defaultNetworkLabel,
            wifiConnected = wifiConnected,
            defaultPath = defaultPath,
            wifiPath = wifiPath,
            otherPaths = otherPaths,
            outcome = outcome,
            headline = headline,
            explanation = explanation,
            troubleshooting = troubleshooting.distinct(),
            warnings = warnings,
            durationMs = totalDurationMs,
        )
    }

    private fun wifiReason(wifiPath: PathProbeResult?, wifiConnected: Boolean): String = when {
        wifiPath == null -> "Wi-Fi is not connected."
        !wifiPath.available -> wifiPath.notes.joinToString(" ").ifBlank { "No usable Wi-Fi network was available." }
        wifiPath.dnsFailure -> "The Wi-Fi-bound DNS lookup failed."
        wifiPath.attempted && !wifiPath.success -> {
            "The Wi-Fi-bound test failed (${DiagnosticsEvaluator.friendlyKindLabel(wifiPath.failureKind ?: FailureKind.OTHER)})."
        }
        else -> if (wifiConnected) "The Wi-Fi path was not confirmed." else "Wi-Fi is not connected."
    }

    private fun primaryFailedPath(
        defaultPath: PathProbeResult,
        wifiPath: PathProbeResult?,
        otherPaths: List<PathProbeResult>,
    ): PathProbeResult? = when {
        defaultPath.attempted && !defaultPath.success -> defaultPath
        wifiPath?.attempted == true && !wifiPath.success -> wifiPath
        else -> otherPaths.firstOrNull { it.attempted && !it.success }
    }

    private fun pathFailureSentence(path: PathProbeResult, request: ServerConnectivityRequest): String {
        val kind = path.failureKind ?: FailureKind.OTHER
        val destination = "${request.host}:${request.port}"
        return when (kind) {
            FailureKind.REFUSED -> "The ${path.label} test: connection refused — the host answered, but no service accepted the connection on port ${request.port}."
            FailureKind.TIMEOUT -> "The ${path.label} test: connection timed out after ${request.timeoutMs} ms."
            FailureKind.DNS_FAILURE -> "The ${path.label} test: DNS resolution failed for ${request.host}."
            FailureKind.NETWORK_UNAVAILABLE -> "The ${path.label} test: the network was unavailable."
            FailureKind.NETWORK_DOWN -> "The ${path.label} test: the network was down."
            FailureKind.UNREACHABLE -> "The ${path.label} test: $destination was unreachable."
            FailureKind.PERMISSION_DENIED -> "The ${path.label} test: Android or a device policy/VPN denied this socket operation."
            FailureKind.BIND_FAILED -> "The ${path.label} test: LocalFlow could not bind its socket to that network."
            FailureKind.RESET -> "The ${path.label} test: the connection was reset."
            FailureKind.OTHER -> "The ${path.label} test failed: ${path.errorMessage ?: "socket error"}."
        }
    }

    private fun failureTroubleshooting(kind: FailureKind?, request: ServerConnectivityRequest): List<String> {
        val endpoint = "${request.host}:${request.port}"
        return when (kind) {
            FailureKind.REFUSED -> listOf(
                "Confirm the server is running and listening on port ${request.port}.",
                "Check that the port is correct; LocalFlow does not assume a default port for any application.",
                "If the server binds only to one interface, confirm it is listening on the LAN/Wi-Fi interface.",
            )
            FailureKind.TIMEOUT -> listOf(
                "Confirm the server is powered on and connected to the same Wi-Fi/LAN.",
                "Check the server firewall or router settings for $endpoint.",
                "Routers with client isolation or guest Wi-Fi can block device-to-device connections.",
            )
            FailureKind.DNS_FAILURE -> listOf(
                "Check the hostname spelling, or enter the server's IP address directly.",
                "Local DNS names may not resolve on every network; use the server's IPv4 or IPv6 address to test connectivity.",
                "If the network uses Private DNS, confirm it can resolve local names.",
            )
            FailureKind.UNREACHABLE, FailureKind.NETWORK_DOWN, FailureKind.NETWORK_UNAVAILABLE -> listOf(
                "Connect to the same Wi-Fi or LAN as the server and run the test again.",
                "Confirm the server address is on a reachable subnet.",
                "Confirm the server has not changed IP address.",
            )
            FailureKind.PERMISSION_DENIED, FailureKind.BIND_FAILED -> listOf(
                "Android, a device policy, or the active VPN blocked this socket path; LocalFlow cannot override that restriction.",
                "Try the test on the default network or disconnect the VPN temporarily to compare results.",
            )
            else -> listOf(
                "Confirm the server is running and reachable at $endpoint.",
                "Check the Wi-Fi/LAN connection and try again.",
            )
        }
    }
}
