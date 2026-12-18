package com.localflow.android.network

import android.net.Network
import android.util.Log
import com.localflow.android.common.IpV4
import com.localflow.android.common.Limits
import com.localflow.android.common.RuleIds
import com.localflow.android.data.di.IoDispatcher
import com.localflow.android.data.platform.ProbeRunner
import com.localflow.android.model.DiagnosticPathKind
import com.localflow.android.model.DiagnosticPreflightFailure
import com.localflow.android.model.DiagnosticReport
import com.localflow.android.model.DiagnosticRequest
import com.localflow.android.model.DiagnosticsEvaluator
import com.localflow.android.model.FailureKind
import com.localflow.android.model.HostKind
import com.localflow.android.model.HostValidation
import com.localflow.android.model.NetworkTransport
import com.localflow.android.model.PathProbeResult
import com.localflow.android.model.ServerConnectivityEvaluator
import com.localflow.android.model.ServerConnectivityReport
import com.localflow.android.model.ServerConnectivityRequest
import com.localflow.android.model.ServerHostValidator
import com.localflow.android.model.ServerTestProgress
import com.localflow.android.model.ConnectivityTestPhase
import com.localflow.android.model.SocketFailureClassifier
import com.localflow.android.model.SocketFailureSignal
import com.localflow.android.model.TcpPhase
import com.localflow.android.model.TcpProbeResult
import com.localflow.android.model.UdpSendObservation
import com.localflow.android.model.VpnObservationClassifier
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.runInterruptible
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Real TCP diagnostics using fresh sockets bound to a selected Android Network when requested.
 * The single-path [run] diagnostic accepts IPv4 literals only and never performs DNS resolution.
 * [testServer] additionally resolves explicit hostnames per path (default and network-bound) and
 * never uses InetAddress.isReachable() or treats UDP send success as reachability proof.
 */
@Singleton
class AndroidProbeRunner @Inject constructor(
    private val networkDataSource: AndroidNetworkDataSource,
    @IoDispatcher private val io: CoroutineDispatcher,
) : ProbeRunner {
    private val serverSocketTester = ServerSocketTester(io)

    override suspend fun run(request: DiagnosticRequest): DiagnosticReport {
        val checkedAt = System.currentTimeMillis()
        val timeoutMs = request.timeoutMs.coerceIn(Limits.MIN_DIAGNOSTIC_TIMEOUT_MS, Limits.MAX_DIAGNOSTIC_TIMEOUT_MS)
        val snapshot = networkDataSource.observation.value
        val defaultNetwork = snapshot.defaultNetwork
        val vpnObservation = VpnObservationClassifier.classify(snapshot)
        val defaultNetworkLabel = defaultNetwork?.selectorLabel ?: "Not reported"
        val defaultIsVpn = defaultNetwork?.isVpn == true
        val ipBytes = IpV4.parseBytes(request.destination)
        if (request.port != null && (request.port !in 1..65535)) {
            return buildReport(
                request = request.copy(timeoutMs = timeoutMs),
                checkedAt = checkedAt,
                defaultNetworkLabel = defaultNetworkLabel,
                defaultIsVpn = defaultIsVpn,
                vpnObservation = vpnObservation,
                preflightFailure = DiagnosticPreflightFailure(FailureKind.OTHER, "Invalid test port."),
            )
        }

        val boundNetwork: Network? = if (request.pathKind == DiagnosticPathKind.NETWORK_BOUND) {
            networkDataSource.networkFor(request.selectedNetworkKey)
        } else {
            null
        }
        if (request.pathKind == DiagnosticPathKind.NETWORK_BOUND && boundNetwork == null) {
            return buildReport(
                request = request.copy(timeoutMs = timeoutMs),
                checkedAt = checkedAt,
                defaultNetworkLabel = defaultNetworkLabel,
                defaultIsVpn = defaultIsVpn,
                vpnObservation = vpnObservation,
                preflightFailure = DiagnosticPreflightFailure(
                    FailureKind.NETWORK_UNAVAILABLE,
                    "The selected network is no longer available. Refresh the network list and run the test again.",
                ),
            )
        }
        if (ipBytes == null) {
            return buildReport(
                request = request.copy(timeoutMs = timeoutMs),
                checkedAt = checkedAt,
                defaultNetworkLabel = defaultNetworkLabel,
                defaultIsVpn = defaultIsVpn,
                vpnObservation = vpnObservation,
                preflightFailure = DiagnosticPreflightFailure(
                    FailureKind.OTHER,
                    "The destination is not a valid IPv4 address.",
                ),
            )
        }

        val port = request.port
        if (port == null) {
            val udp = if (request.udpProbeEnabled) {
                runUdpObservation(request.destination, ipBytes, 0, boundNetwork)
            } else {
                null
            }
            return buildReport(
                request = request.copy(timeoutMs = timeoutMs),
                checkedAt = checkedAt,
                defaultNetworkLabel = defaultNetworkLabel,
                defaultIsVpn = defaultIsVpn,
                vpnObservation = vpnObservation,
                udp = udp,
            )
        }

        val primaryTcp = runTcpProbe(
            destination = request.destination,
            ipBytes = ipBytes,
            port = port,
            timeoutMs = timeoutMs,
            network = boundNetwork,
            boundToSelectedNetwork = boundNetwork != null,
        )

        var control: TcpProbeResult? = null
        var controlNote: String? = null
        val bindPermissionFailure = !primaryTcp.success &&
            (primaryTcp.errorKind == FailureKind.BIND_FAILED || primaryTcp.errorKind == FailureKind.PERMISSION_DENIED)
        if (request.pathKind == DiagnosticPathKind.NETWORK_BOUND && bindPermissionFailure) {
            control = runTcpProbe(
                destination = request.destination,
                ipBytes = ipBytes,
                port = port,
                timeoutMs = timeoutMs,
                network = null,
                boundToSelectedNetwork = false,
            )
            controlNote = "System default control (unbound; may use the active VPN)."
        } else if (request.pathKind == DiagnosticPathKind.SYSTEM_DEFAULT) {
            controlNote = "Not run — system default selected."
        } else if (!primaryTcp.success) {
            controlNote = "Not run — failure is not a permission or binding error."
        }

        val udp = if (request.udpProbeEnabled) {
            runUdpObservation(request.destination, ipBytes, port, boundNetwork)
        } else {
            null
        }

        return buildReport(
            request = request.copy(timeoutMs = timeoutMs),
            checkedAt = checkedAt,
            defaultNetworkLabel = defaultNetworkLabel,
            defaultIsVpn = defaultIsVpn,
            vpnObservation = vpnObservation,
            tcp = primaryTcp,
            control = control,
            controlNote = controlNote,
            udp = udp,
        )
    }

    private suspend fun runTcpProbe(
        destination: String,
        ipBytes: ByteArray,
        port: Int,
        timeoutMs: Int,
        network: Network?,
        boundToSelectedNetwork: Boolean,
    ): TcpProbeResult = runInterruptible(io) {
        val startedNanos = System.nanoTime()
        val socket = Socket()
        try {
            if (boundToSelectedNetwork && network != null) {
                try {
                    network.bindSocket(socket)
                } catch (error: SecurityException) {
                    return@runInterruptible bindFailure(destination, port, startedNanos, error, TcpPhase.BIND, boundToSelectedNetwork)
                } catch (error: Exception) {
                    return@runInterruptible bindFailure(destination, port, startedNanos, error, TcpPhase.BIND, boundToSelectedNetwork)
                }
            }
            val address = InetAddress.getByAddress(ipBytes)
            socket.soTimeout = timeoutMs
            try {
                socket.connect(InetSocketAddress(address, port), timeoutMs)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                val duration = elapsedMs(startedNanos)
                val kind = SocketFailureClassifier.classify(
                    SocketFailureSignal(
                        exceptionType = error.javaClass.simpleName,
                        message = error.message,
                        phase = TcpPhase.CONNECT,
                        boundToNetwork = boundToSelectedNetwork,
                    ),
                )
                TcpProbeResult(
                    destination = destination,
                    port = port,
                    success = false,
                    boundToSelectedNetwork = boundToSelectedNetwork,
                    durationMs = duration,
                    localAddress = safeLocalAddress(socket),
                    errorKind = kind,
                    errorMessage = friendlyErrorMessage(kind, error),
                    rawDetail = "${error.javaClass.simpleName}: ${error.message.orEmpty()}".take(300),
                    phase = TcpPhase.CONNECT,
                )
            }.let { failure ->
                if (failure is TcpProbeResult) {
                    failure
                } else {
                    val duration = elapsedMs(startedNanos)
                    TcpProbeResult(
                        destination = destination,
                        port = port,
                        success = true,
                        boundToSelectedNetwork = boundToSelectedNetwork,
                        durationMs = duration,
                        localAddress = safeLocalAddress(socket),
                        phase = TcpPhase.CONNECT,
                    )
                }
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            val duration = elapsedMs(startedNanos)
            val phase = if (boundToSelectedNetwork && error is SecurityException) TcpPhase.BIND else TcpPhase.CONNECT
            val kind = SocketFailureClassifier.classify(
                SocketFailureSignal(
                    exceptionType = error.javaClass.simpleName,
                    message = error.message,
                    phase = phase,
                    boundToNetwork = boundToSelectedNetwork,
                ),
            )
            TcpProbeResult(
                destination = destination,
                port = port,
                success = false,
                boundToSelectedNetwork = boundToSelectedNetwork,
                durationMs = duration,
                localAddress = null,
                errorKind = kind,
                errorMessage = friendlyErrorMessage(kind, error),
                rawDetail = "${error.javaClass.simpleName}: ${error.message.orEmpty()}".take(300),
                phase = phase,
            )
        } finally {
            runCatching { socket.close() }
        }
    }

    private fun bindFailure(
        destination: String,
        port: Int,
        startedNanos: Long,
        error: Exception,
        phase: TcpPhase,
        boundToSelectedNetwork: Boolean,
    ): TcpProbeResult {
        val kind = SocketFailureClassifier.classify(
            SocketFailureSignal(
                exceptionType = error.javaClass.simpleName,
                message = error.message,
                phase = phase,
                boundToNetwork = boundToSelectedNetwork,
            ),
        )
        return TcpProbeResult(
            destination = destination,
            port = port,
            success = false,
            boundToSelectedNetwork = boundToSelectedNetwork,
            durationMs = elapsedMs(startedNanos),
            localAddress = null,
            errorKind = kind,
            errorMessage = friendlyErrorMessage(kind, error),
            rawDetail = "${error.javaClass.simpleName}: ${error.message.orEmpty()}".take(300),
            phase = phase,
        )
    }

    private suspend fun runUdpObservation(
        destination: String,
        ipBytes: ByteArray,
        port: Int,
        network: Network?,
    ): UdpSendObservation? {
        if (port !in 1..65535) return null
        return runInterruptible(io) {
            val payload = "LocalFlow".toByteArray(Charsets.UTF_8)
            val socket = try {
                DatagramSocket()
            } catch (error: Exception) {
                return@runInterruptible UdpSendObservation(
                    destination = destination,
                    port = port,
                    bytesSent = 0,
                    accepted = false,
                    errorMessage = error.message ?: error.javaClass.simpleName,
                )
            }
            try {
                if (network != null) {
                    try {
                        network.bindSocket(socket)
                    } catch (error: Exception) {
                        return@runInterruptible UdpSendObservation(
                            destination = destination,
                            port = port,
                            bytesSent = 0,
                            accepted = false,
                            errorMessage = "Bind failed: ${error.message ?: error.javaClass.simpleName}",
                        )
                    }
                }
                val address = InetAddress.getByAddress(ipBytes)
                socket.send(DatagramPacket(payload, payload.size, InetSocketAddress(address, port)))
                UdpSendObservation(
                    destination = destination,
                    port = port,
                    bytesSent = payload.size,
                    accepted = true,
                    errorMessage = null,
                )
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                UdpSendObservation(
                    destination = destination,
                    port = port,
                    bytesSent = 0,
                    accepted = false,
                    errorMessage = error.message ?: error.javaClass.simpleName,
                )
            } finally {
                runCatching { socket.close() }
            }
        }
    }

    override suspend fun testServer(
        request: ServerConnectivityRequest,
        onProgress: (ServerTestProgress) -> Unit,
    ): ServerConnectivityReport {
        val startedNanos = System.nanoTime()
        val timeoutMs = request.timeoutMs.coerceIn(Limits.MIN_DIAGNOSTIC_TIMEOUT_MS, Limits.MAX_DIAGNOSTIC_TIMEOUT_MS)
        val snapshot = networkDataSource.observation.value
        val vpnObservation = VpnObservationClassifier.classify(snapshot)
        val hostValidation = ServerHostValidator.validate(request.host)
        val host = (hostValidation as? HostValidation.Valid)?.canonical ?: request.host.trim()
        val hostKind = (hostValidation as? HostValidation.Valid)?.kind ?: HostKind.HOSTNAME
        onProgress(ServerTestProgress(ConnectivityTestPhase.CHECKING_NETWORK))

        val defaultNetwork = snapshot.defaultNetwork
        val defaultNetworkLabel = defaultNetwork?.selectorLabel ?: "No default network"
        val defaultPath: PathProbeResult
        if (defaultNetwork == null) {
            defaultPath = PathProbeResult(
                pathId = "default",
                label = "Default network",
                boundToNetwork = false,
                available = false,
                attempted = false,
                failureKind = FailureKind.NETWORK_UNAVAILABLE,
                notes = listOf("Android reports no active default network, so the default path could not be tested."),
            )
            onProgress(
                ServerTestProgress(
                    ConnectivityTestPhase.TESTING_CONNECTION,
                    detail = "Default network unavailable",
                    completedPath = defaultPath,
                ),
            )
        } else {
            defaultPath = serverSocketTester.testPath(
                pathId = "default",
                label = "Default network",
                host = host,
                hostKind = hostKind,
                port = request.port,
                timeoutMs = timeoutMs,
                boundToNetwork = false,
                networkLabel = defaultNetwork.selectorLabel,
                interfaceName = defaultNetwork.interfaceName,
                resolve = { name -> InetAddress.getAllByName(name).toList() },
                bind = null,
                onResolving = {
                    onProgress(ServerTestProgress(ConnectivityTestPhase.RESOLVING_SERVER, detail = "Default network"))
                },
                onConnecting = {
                    onProgress(ServerTestProgress(ConnectivityTestPhase.TESTING_CONNECTION, detail = "Default network"))
                },
            )
            onProgress(
                ServerTestProgress(
                    ConnectivityTestPhase.TESTING_CONNECTION,
                    detail = "Default network: ${defaultPath.statusText}",
                    completedPath = defaultPath,
                ),
            )
        }

        val nonVpnNetworks = snapshot.nonVpnNetworks
        val wifiNetwork = nonVpnNetworks.firstOrNull { it.transports.contains(NetworkTransport.WIFI) }
        val wifiConnected = wifiNetwork != null
        val wifiPath: PathProbeResult? = if (wifiNetwork == null) {
            null
        } else {
            val wifiHandle = networkDataSource.networkFor(wifiNetwork.runtimeKey)
            if (wifiHandle == null) {
                val unavailable = PathProbeResult(
                    pathId = "wifi",
                    label = "Wi-Fi",
                    boundToNetwork = true,
                    networkLabel = wifiNetwork.selectorLabel,
                    interfaceName = wifiNetwork.interfaceName,
                    available = false,
                    attempted = false,
                    failureKind = FailureKind.NETWORK_UNAVAILABLE,
                    notes = listOf("Wi-Fi was reported, but Android no longer exposes a usable Wi-Fi network handle."),
                )
                onProgress(
                    ServerTestProgress(
                        ConnectivityTestPhase.CHECKING_WIFI_REACHABILITY,
                        detail = "Wi-Fi unavailable",
                        completedPath = unavailable,
                    ),
                )
                unavailable
            } else {
                onProgress(
                    ServerTestProgress(
                        ConnectivityTestPhase.CHECKING_WIFI_REACHABILITY,
                        detail = wifiNetwork.selectorLabel,
                    ),
                )
                val result = serverSocketTester.testPath(
                    pathId = "wifi",
                    label = "Wi-Fi",
                    host = host,
                    hostKind = hostKind,
                    port = request.port,
                    timeoutMs = timeoutMs,
                    boundToNetwork = true,
                    networkLabel = wifiNetwork.selectorLabel,
                    interfaceName = wifiNetwork.interfaceName,
                    resolve = { name -> wifiHandle.getAllByName(name).toList() },
                    bind = { socket -> wifiHandle.bindSocket(socket) },
                    onResolving = {
                        onProgress(ServerTestProgress(ConnectivityTestPhase.RESOLVING_SERVER, detail = "Wi-Fi"))
                    },
                    onConnecting = {
                        onProgress(ServerTestProgress(ConnectivityTestPhase.TESTING_CONNECTION, detail = "Wi-Fi"))
                    },
                )
                onProgress(
                    ServerTestProgress(
                        ConnectivityTestPhase.CHECKING_WIFI_REACHABILITY,
                        detail = "Wi-Fi: ${result.statusText}",
                        completedPath = result,
                    ),
                )
                result
            }
        }

        val otherNetworks = nonVpnNetworks
            .filter { !it.transports.contains(NetworkTransport.WIFI) && it.runtimeKey != snapshot.defaultNetworkKey }
            .sortedBy { it.transport.rank }
            .take(2)
        val otherPaths = mutableListOf<PathProbeResult>()
        for ((index, network) in otherNetworks.withIndex()) {
            val pathId = "other-${network.transport.name.lowercase()}-$index"
            val label = "${network.transport.label} network"
            val handle = networkDataSource.networkFor(network.runtimeKey)
            if (handle == null) {
                val unavailable = PathProbeResult(
                    pathId = pathId,
                    label = label,
                    boundToNetwork = true,
                    networkLabel = network.selectorLabel,
                    interfaceName = network.interfaceName,
                    available = false,
                    attempted = false,
                    failureKind = FailureKind.NETWORK_UNAVAILABLE,
                    notes = listOf("$label was reported, but Android no longer exposes a usable network handle."),
                )
                otherPaths += unavailable
                onProgress(
                    ServerTestProgress(
                        ConnectivityTestPhase.TESTING_CONNECTION,
                        detail = "$label unavailable",
                        completedPath = unavailable,
                    ),
                )
                continue
            }
            val result = serverSocketTester.testPath(
                pathId = pathId,
                label = label,
                host = host,
                hostKind = hostKind,
                port = request.port,
                timeoutMs = timeoutMs,
                boundToNetwork = true,
                networkLabel = network.selectorLabel,
                interfaceName = network.interfaceName,
                resolve = { name -> handle.getAllByName(name).toList() },
                bind = { socket -> handle.bindSocket(socket) },
                onResolving = {
                    onProgress(ServerTestProgress(ConnectivityTestPhase.RESOLVING_SERVER, detail = label))
                },
                onConnecting = {
                    onProgress(ServerTestProgress(ConnectivityTestPhase.TESTING_CONNECTION, detail = label))
                },
            )
            otherPaths += result
            onProgress(
                ServerTestProgress(
                    ConnectivityTestPhase.TESTING_CONNECTION,
                    detail = "$label: ${result.statusText}",
                    completedPath = result,
                ),
            )
        }

        onProgress(ServerTestProgress(ConnectivityTestPhase.PREPARING_RESULTS))
        val resolvedAddresses = buildList {
            defaultPath.resolvedAddress?.let { add(it) }
            wifiPath?.resolvedAddress?.let { add(it) }
            otherPaths.forEach { path -> path.resolvedAddress?.let { add(it) } }
        }
        val hostnameWasResolved = hostKind == HostKind.HOSTNAME && resolvedAddresses.isNotEmpty()
        val report = ServerConnectivityEvaluator.evaluate(
            request = ServerConnectivityRequest(host = host, port = request.port, timeoutMs = timeoutMs),
            defaultPath = defaultPath,
            wifiPath = wifiPath,
            otherPaths = otherPaths.toList(),
            vpnObserved = vpnObservation.vpnTransportObserved,
            defaultNetworkIsVpn = vpnObservation.defaultNetworkIsVpn,
            defaultNetworkLabel = defaultNetworkLabel,
            wifiConnected = wifiConnected,
            resolvedAddresses = resolvedAddresses,
            hostnameWasResolved = hostnameWasResolved,
            totalDurationMs = elapsedMs(startedNanos),
        )
        Log.i(
            TAG,
            "Server connectivity test complete: outcome=${report.outcome.wire}, host=${report.host}:${report.port}, " +
                "default=${defaultPath.statusText}, wifi=${wifiPath?.statusText ?: "not tested"}, vpn=${report.vpnObserved}",
        )
        return report
    }

    private fun buildReport(
        request: DiagnosticRequest,
        checkedAt: Long,
        defaultNetworkLabel: String,
        defaultIsVpn: Boolean,
        vpnObservation: com.localflow.android.model.VpnObservation,
        preflightFailure: DiagnosticPreflightFailure? = null,
        tcp: TcpProbeResult? = null,
        control: TcpProbeResult? = null,
        controlNote: String? = null,
        udp: UdpSendObservation? = null,
    ): DiagnosticReport {
        val evaluation = DiagnosticsEvaluator.evaluate(
            request = request,
            preflightFailure = preflightFailure,
            tcp = tcp,
            control = control,
            udp = udp,
            defaultNetworkIsVpn = defaultIsVpn,
            vpnTransportObserved = vpnObservation.vpnTransportObserved,
            vpnOwner = vpnObservation.owner,
        )
        return DiagnosticReport(
            id = RuleIds.newId(),
            checkedAtEpochMs = checkedAt,
            destination = request.destination,
            port = request.port,
            pathKind = request.pathKind,
            selectedNetworkLabel = request.selectedNetworkLabel,
            selectedInterfaceName = request.selectedInterfaceName,
            selectedGateway = request.selectedGateway,
            defaultNetworkLabel = defaultNetworkLabel,
            defaultNetworkIsVpn = defaultIsVpn,
            vpnTransportObserved = vpnObservation.vpnTransportObserved,
            vpnOwner = vpnObservation.owner,
            timeoutMs = request.timeoutMs,
            udpProbeEnabled = request.udpProbeEnabled,
            boundToSelectedNetwork = tcp?.boundToSelectedNetwork == true,
            bindError = tcp?.takeIf {
                it.errorKind == FailureKind.BIND_FAILED || it.errorKind == FailureKind.PERMISSION_DENIED
            }?.errorMessage,
            tcp = tcp,
            systemDefaultControl = control,
            controlNote = controlNote,
            udp = udp,
            reachable = evaluation.reachable,
            outcome = evaluation.outcome,
            failureKind = evaluation.failureKind,
            failureLayer = evaluation.failureLayer,
            diagnosis = evaluation.diagnosis,
            reachabilityDetail = evaluation.reachabilityDetail,
            warnings = evaluation.warnings,
            matchingRuleId = request.matchingRuleId,
        )
    }

    private fun friendlyErrorMessage(kind: FailureKind, error: Exception): String = when (kind) {
        FailureKind.TIMEOUT -> "Connection timed out"
        FailureKind.REFUSED -> "Connection refused"
        FailureKind.UNREACHABLE -> "Host or network unreachable"
        FailureKind.NETWORK_DOWN -> "Network is down"
        FailureKind.NETWORK_UNAVAILABLE -> "Selected network is unavailable"
        FailureKind.PERMISSION_DENIED -> "Permission or platform restriction"
        FailureKind.BIND_FAILED -> "Could not bind socket to the selected network"
        FailureKind.DNS_FAILURE -> "DNS resolution failed"
        FailureKind.RESET -> "Connection reset"
        FailureKind.OTHER -> error.message ?: error.javaClass.simpleName
    }

    private fun safeLocalAddress(socket: Socket): String? = try {
        socket.localSocketAddress?.toString()
    } catch (_: Exception) {
        null
    }

    private fun elapsedMs(startedNanos: Long): Long =
        ((System.nanoTime() - startedNanos) / 1_000_000L).coerceAtLeast(0L)

    @Suppress("unused")
    private fun logIgnored(error: Exception) {
        Log.w(TAG, "Socket operation ended with ${error.javaClass.simpleName}")
    }

    private companion object {
        const val TAG = "LocalFlowProbe"
    }
}
