package com.localflow.android.model

import com.localflow.android.common.Limits
import com.localflow.android.common.TimeFormatter
import kotlinx.serialization.Serializable

data class DiagnosticRequest(
    val destination: String,
    val port: Int? = null,
    /** Runtime key of the selected non-VPN network, or null for an unbound system-default test. */
    val selectedNetworkKey: String? = null,
    val selectedNetworkLabel: String = "System default",
    val selectedInterfaceName: String? = null,
    val selectedGateway: String? = null,
    val timeoutMs: Int = Limits.DEFAULT_DIAGNOSTIC_TIMEOUT_MS,
    val udpProbeEnabled: Boolean = false,
    val matchingRuleId: String? = null,
    val matchingRulePolicy: IpPolicy? = null,
) {
    val pathKind: DiagnosticPathKind
        get() = if (selectedNetworkKey != null) DiagnosticPathKind.NETWORK_BOUND else DiagnosticPathKind.SYSTEM_DEFAULT
}

@Serializable
data class TcpProbeResult(
    val destination: String,
    val port: Int,
    val success: Boolean,
    val attempted: Boolean = true,
    val boundToSelectedNetwork: Boolean = false,
    val durationMs: Long? = null,
    val localAddress: String? = null,
    val errorKind: FailureKind? = null,
    val errorMessage: String? = null,
    val rawDetail: String? = null,
    val phase: TcpPhase = TcpPhase.NONE,
)

data class DiagnosticPreflightFailure(
    val kind: FailureKind,
    val message: String,
)

@Serializable
data class UdpSendObservation(
    val destination: String,
    val port: Int,
    val bytesSent: Int,
    val accepted: Boolean,
    val errorMessage: String? = null,
)

@Serializable
data class DiagnosticReport(
    val id: String,
    val checkedAtEpochMs: Long,
    val destination: String,
    val port: Int? = null,
    val pathKind: DiagnosticPathKind = DiagnosticPathKind.SYSTEM_DEFAULT,
    val selectedNetworkLabel: String = "System default",
    val selectedInterfaceName: String? = null,
    val selectedGateway: String? = null,
    val defaultNetworkLabel: String = "Not reported",
    val defaultNetworkIsVpn: Boolean = false,
    val vpnTransportObserved: Boolean = false,
    val vpnOwner: VpnOwnerCategory = VpnOwnerCategory.NONE,
    val timeoutMs: Int = Limits.DEFAULT_DIAGNOSTIC_TIMEOUT_MS,
    val udpProbeEnabled: Boolean = false,
    val boundToSelectedNetwork: Boolean = false,
    val bindError: String? = null,
    val tcp: TcpProbeResult? = null,
    val systemDefaultControl: TcpProbeResult? = null,
    val controlNote: String? = null,
    val udp: UdpSendObservation? = null,
    val reachable: Boolean = false,
    val outcome: DiagnosticOutcome = DiagnosticOutcome.CONFIGURED,
    val failureKind: FailureKind? = null,
    val failureLayer: FailureLayer = FailureLayer.NONE,
    val diagnosis: String = "",
    val reachabilityDetail: String = "",
    val warnings: List<String> = emptyList(),
    val matchingRuleId: String? = null,
) {
    val icmpAvailable: Boolean get() = false
    val gatewayControlAvailable: Boolean get() = false
    val checkedAtLabel: String get() = TimeFormatter.formatDateTime(checkedAtEpochMs)
    val endpointLabel: String get() = if (port != null) "$destination:$port" else destination

    companion object {
        const val FOOTER_NOTE =
            "Sockets used by this test belong to LocalFlow; Android routing for other apps is not changed. " +
                "A TCP success proves only reachability from this device/network to that port at this time."
    }
}

data class SocketFailureSignal(
    val exceptionType: String,
    val message: String?,
    val phase: TcpPhase,
    val boundToNetwork: Boolean,
)

/** Exception/message-based classifier; documented as heuristic because Android does not expose Winsock codes. */
object SocketFailureClassifier {
    fun classify(signal: SocketFailureSignal): FailureKind {
        val type = signal.exceptionType
        val msg = signal.message.orEmpty().lowercase()
        val permissionMarkers = listOf(
            "eacces", "eperm", "permission denied", "operation not permitted", "not permitted",
        )
        val isSecurity = type.contains("SecurityException")
        val isPermission = isSecurity || permissionMarkers.any { msg.contains(it) }
        if (signal.phase == TcpPhase.BIND) {
            return if (isPermission) FailureKind.PERMISSION_DENIED else FailureKind.BIND_FAILED
        }
        if (type.contains("SocketTimeoutException") || msg.contains("timeout") || msg.contains("timed out")) {
            return FailureKind.TIMEOUT
        }
        if (isPermission) return FailureKind.PERMISSION_DENIED
        if (type.contains("UnknownHostException")) return FailureKind.DNS_FAILURE
        if (type.contains("NoRouteToHostException") || msg.contains("no route to host") ||
            msg.contains("unreachable") || msg.contains("enetunreach") || msg.contains("ehostunreach")
        ) {
            return FailureKind.UNREACHABLE
        }
        if (msg.contains("network is down") || msg.contains("enetdown")) return FailureKind.NETWORK_DOWN
        if (type.contains("ConnectException") && (msg.contains("refused") || msg.contains("econnrefused"))) {
            return FailureKind.REFUSED
        }
        if (type.contains("SocketException") && msg.contains("refused")) return FailureKind.REFUSED
        if (msg.contains("reset") || msg.contains("econnreset") || msg.contains("broken pipe")) {
            return FailureKind.RESET
        }
        return FailureKind.OTHER
    }
}

data class DiagnosticEvaluation(
    val reachable: Boolean,
    val outcome: DiagnosticOutcome,
    val failureKind: FailureKind?,
    val failureLayer: FailureLayer,
    val diagnosis: String,
    val reachabilityDetail: String,
    val warnings: List<String>,
)

object DiagnosticsEvaluator {
    fun evaluate(
        request: DiagnosticRequest,
        preflightFailure: DiagnosticPreflightFailure? = null,
        tcp: TcpProbeResult? = null,
        control: TcpProbeResult? = null,
        udp: UdpSendObservation? = null,
        defaultNetworkIsVpn: Boolean = false,
        vpnTransportObserved: Boolean = false,
        vpnOwner: VpnOwnerCategory = VpnOwnerCategory.NONE,
    ): DiagnosticEvaluation {
        val warnings = buildList {
            if (vpnTransportObserved && vpnOwner != VpnOwnerCategory.LOCALFLOW) {
                add("A third-party VPN is active. LocalFlow cannot verify or change its routes.")
            }
            if (vpnOwner == VpnOwnerCategory.LOCALFLOW) {
                add("LocalFlow VPN is active. This diagnostic uses LocalFlow's own socket on the selected network, not traffic inside the LocalFlow tunnel.")
            }
            if (defaultNetworkIsVpn && request.pathKind == DiagnosticPathKind.NETWORK_BOUND) {
                add("The system default network is a VPN. This test is bound to the selected non-VPN network; it does not prove how other apps are routed.")
            }
        }
        if (preflightFailure != null) {
            return DiagnosticEvaluation(
                reachable = false,
                outcome = DiagnosticOutcome.BLOCKED_OR_FAILED,
                failureKind = preflightFailure.kind,
                failureLayer = FailureLayer.PROBE_BIND,
                diagnosis = preflightFailure.message,
                reachabilityDetail = "Test not run — ${preflightFailure.kind.token}",
                warnings = warnings,
            )
        }
        if (request.port == null) {
            val udpDetail = if (udp != null) {
                if (udp.accepted) {
                    "UDP datagram sent (${udp.bytesSent} bytes) to ${udp.destination}:${udp.port} — send accepted; delivery not proven."
                } else {
                    "UDP send to ${udp.destination}:${udp.port} failed: ${udp.errorMessage ?: "socket error"} — delivery not proven."
                }
            } else {
                null
            }
            val diagnosis = buildString {
                append("No TCP test port was configured, so LocalFlow did not test a service. Add a TCP port for a definitive probe.")
                if (udpDetail != null) append(' ').append(udpDetail)
            }
            return DiagnosticEvaluation(
                reachable = false,
                outcome = DiagnosticOutcome.CONFIGURED,
                failureKind = null,
                failureLayer = FailureLayer.NONE,
                diagnosis = diagnosis,
                reachabilityDetail = udpDetail ?: "No TCP test port configured",
                warnings = warnings,
            )
        }
        if (tcp == null) {
            return DiagnosticEvaluation(
                reachable = false,
                outcome = DiagnosticOutcome.BLOCKED_OR_FAILED,
                failureKind = FailureKind.OTHER,
                failureLayer = FailureLayer.DESTINATION,
                diagnosis = "LocalFlow did not receive a TCP result for this test. Run the diagnostic again.",
                reachabilityDetail = "No TCP result",
                warnings = warnings,
            )
        }
        if (tcp.success) {
            val duration = tcp.durationMs ?: 0L
            val source = tcp.localAddress ?: "unknown local address"
            return DiagnosticEvaluation(
                reachable = true,
                outcome = DiagnosticOutcome.CONNECTIVITY_VERIFIED,
                failureKind = null,
                failureLayer = FailureLayer.NONE,
                diagnosis = "TCP connected to ${tcp.destination}:${tcp.port} in $duration ms from local socket $source. " +
                    "This proves only that the destination accepted LocalFlow's connection on that port at that time.",
                reachabilityDetail = "Connected in $duration ms · actual source $source",
                warnings = warnings,
            )
        }
        val kind = tcp.errorKind ?: FailureKind.OTHER
        val bindPermissionFailure = kind == FailureKind.BIND_FAILED || kind == FailureKind.PERMISSION_DENIED
        val controlSucceeded = control?.success == true
        val layer: FailureLayer
        val diagnosis: String
        if (request.pathKind == DiagnosticPathKind.NETWORK_BOUND && bindPermissionFailure && controlSucceeded) {
            layer = FailureLayer.LOCAL_FILTER
            diagnosis = "The selected network path was blocked, while the unbound system default control succeeded " +
                "(it may use an active VPN or another path). If you expected the selected network to work, " +
                "a VPN lockdown, per-app VPN exclusion, or device policy may be blocking non-VPN traffic."
        } else {
            layer = when (kind) {
                FailureKind.BIND_FAILED -> FailureLayer.PROBE_BIND
                FailureKind.PERMISSION_DENIED -> FailureLayer.LOCAL_FILTER
                FailureKind.UNREACHABLE, FailureKind.NETWORK_DOWN, FailureKind.NETWORK_UNAVAILABLE -> FailureLayer.NETWORK
                else -> FailureLayer.DESTINATION
            }
            diagnosis = when (kind) {
                FailureKind.TIMEOUT -> "The TCP connection to ${tcp.destination}:${tcp.port} timed out after ${request.timeoutMs} ms. " +
                    "The destination did not answer; it may be offline, the port may be filtered, or the selected path may be blocked."
                FailureKind.REFUSED -> "The destination actively refused the connection on port ${tcp.port}. " +
                    "The host is reachable, but no service is accepting connections on that port."
                FailureKind.UNREACHABLE -> "Android could not find a route to ${tcp.destination} on the selected network."
                FailureKind.NETWORK_DOWN -> "The selected network is down."
                FailureKind.NETWORK_UNAVAILABLE -> "The selected network is no longer available. Refresh the network list and run the test again."
                FailureKind.BIND_FAILED -> "LocalFlow could not bind its test socket to the selected network. " +
                    "Refresh the network state and try again."
                FailureKind.PERMISSION_DENIED -> "Android, a device policy, or the active VPN configuration did not permit this socket operation on the selected path. " +
                    "LocalFlow cannot override VPN or device restrictions."
                FailureKind.DNS_FAILURE -> "The destination name could not be resolved. LocalFlow diagnostics use literal IPv4 addresses and do not perform DNS lookups."
                FailureKind.RESET -> "The connection was reset before the test completed."
                FailureKind.OTHER -> "The TCP connection failed: ${tcp.errorMessage ?: "unknown socket error"}."
            }
        }
        val extraWarnings = buildList {
            addAll(warnings)
            if (request.pathKind == DiagnosticPathKind.NETWORK_BOUND && bindPermissionFailure && controlSucceeded) {
                add("If you expected the selected Wi-Fi network to work, a VPN lockdown, per-app VPN exclusion, or device policy may be blocking non-VPN traffic.")
            }
            if (control != null && !control.success && bindPermissionFailure) {
                add("The unbound system default control also failed (${control.errorMessage ?: control.errorKind?.token ?: "socket error"}).")
            }
        }
        return DiagnosticEvaluation(
            reachable = false,
            outcome = DiagnosticOutcome.BLOCKED_OR_FAILED,
            failureKind = kind,
            failureLayer = layer,
            diagnosis = diagnosis,
            reachabilityDetail = "TCP failed — ${friendlyKindLabel(kind)}",
            warnings = extraWarnings,
        )
    }

    fun friendlyKindLabel(kind: FailureKind): String = when (kind) {
        FailureKind.TIMEOUT -> "timed out"
        FailureKind.REFUSED -> "connection refused"
        FailureKind.UNREACHABLE -> "host unreachable"
        FailureKind.NETWORK_DOWN -> "network down"
        FailureKind.NETWORK_UNAVAILABLE -> "network unavailable"
        FailureKind.PERMISSION_DENIED -> "permission or platform restriction"
        FailureKind.BIND_FAILED -> "socket binding failed"
        FailureKind.DNS_FAILURE -> "DNS resolution failed"
        FailureKind.RESET -> "connection reset"
        FailureKind.OTHER -> "socket failure"
    }
}
