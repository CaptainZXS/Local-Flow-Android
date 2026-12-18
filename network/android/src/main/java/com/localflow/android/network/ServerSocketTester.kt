package com.localflow.android.network

import com.localflow.android.model.FailureKind
import com.localflow.android.model.HostKind
import com.localflow.android.model.PathProbeResult
import com.localflow.android.model.SocketFailureClassifier
import com.localflow.android.model.SocketFailureSignal
import com.localflow.android.model.TcpPhase
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.runInterruptible
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.UnknownHostException

/**
 * Real TCP path tester used by [AndroidProbeRunner.testServer]. It performs optional DNS
 * resolution through the supplied resolver (an Android [android.net.Network] resolver for
 * network-bound paths) and one TCP connect per resolved address using fresh sockets. Sockets are
 * optionally bound with the supplied callback before connecting. Work is always dispatched on IO.
 *
 * This class deliberately has no Android imports so its socket behavior can be verified on a JVM
 * against controlled local servers.
 */
class ServerSocketTester(
    private val io: CoroutineDispatcher,
) {
    suspend fun testPath(
        pathId: String,
        label: String,
        host: String,
        hostKind: HostKind,
        port: Int,
        timeoutMs: Int,
        boundToNetwork: Boolean,
        networkLabel: String?,
        interfaceName: String?,
        available: Boolean = true,
        unavailableNote: String? = null,
        resolve: (String) -> List<InetAddress>,
        bind: ((Socket) -> Unit)? = null,
        onResolving: (() -> Unit)? = null,
        onConnecting: (() -> Unit)? = null,
    ): PathProbeResult {
        if (!available) {
            return PathProbeResult(
                pathId = pathId,
                label = label,
                boundToNetwork = boundToNetwork,
                networkLabel = networkLabel,
                interfaceName = interfaceName,
                available = false,
                attempted = false,
                failureKind = FailureKind.NETWORK_UNAVAILABLE,
                notes = listOfNotNull(unavailableNote),
            )
        }
        return runInterruptible(io) {
            testPathBlocking(
                pathId = pathId,
                label = label,
                host = host,
                hostKind = hostKind,
                port = port,
                timeoutMs = timeoutMs,
                boundToNetwork = boundToNetwork,
                networkLabel = networkLabel,
                interfaceName = interfaceName,
                resolve = resolve,
                bind = bind,
                onResolving = onResolving,
                onConnecting = onConnecting,
            )
        }
    }

    private fun testPathBlocking(
        pathId: String,
        label: String,
        host: String,
        hostKind: HostKind,
        port: Int,
        timeoutMs: Int,
        boundToNetwork: Boolean,
        networkLabel: String?,
        interfaceName: String?,
        resolve: (String) -> List<InetAddress>,
        bind: ((Socket) -> Unit)?,
        onResolving: (() -> Unit)?,
        onConnecting: (() -> Unit)?,
    ): PathProbeResult {
        val startedNanos = System.nanoTime()
        val addresses: List<InetAddress>
        if (hostKind == HostKind.HOSTNAME) {
            onResolving?.invoke()
            val resolved = try {
                resolve(host)
            } catch (error: CancellationException) {
                throw error
            } catch (error: UnknownHostException) {
                return failureResult(
                    pathId, label, boundToNetwork, networkLabel, interfaceName,
                    startedNanos = startedNanos,
                    preparedNanos = System.nanoTime(),
                    kind = FailureKind.DNS_FAILURE,
                    error = error,
                    message = "DNS resolution failed for $host",
                    resolvedAddress = null,
                )
            } catch (error: SecurityException) {
                return failureResult(
                    pathId, label, boundToNetwork, networkLabel, interfaceName,
                    startedNanos = startedNanos,
                    preparedNanos = System.nanoTime(),
                    kind = FailureKind.PERMISSION_DENIED,
                    error = error,
                    message = "Permission or platform restriction prevented DNS resolution",
                    resolvedAddress = null,
                )
            } catch (error: Exception) {
                val kind = SocketFailureClassifier.classify(
                    SocketFailureSignal(error.javaClass.simpleName, error.message, TcpPhase.CONNECT, boundToNetwork),
                )
                return failureResult(
                    pathId, label, boundToNetwork, networkLabel, interfaceName,
                    startedNanos = startedNanos,
                    preparedNanos = System.nanoTime(),
                    kind = kind,
                    error = error,
                    message = friendlyErrorMessage(kind, error),
                    resolvedAddress = null,
                )
            }
            if (resolved.isEmpty()) {
                return PathProbeResult(
                    pathId = pathId,
                    label = label,
                    boundToNetwork = boundToNetwork,
                    networkLabel = networkLabel,
                    interfaceName = interfaceName,
                    attempted = true,
                    dnsFailure = true,
                    durationMs = elapsedMs(startedNanos),
                    failureKind = FailureKind.DNS_FAILURE,
                    errorMessage = "DNS resolution returned no addresses for $host",
                )
            }
            addresses = resolved
                .sortedWith(compareBy<InetAddress> { if (it is Inet4Address) 0 else 1 })
                .take(MAX_ADDRESS_ATTEMPTS)
        } else {
            val address = try {
                when (hostKind) {
                    HostKind.IPV4 -> InetAddress.getByAddress(parseIpv4Bytes(host))
                    HostKind.IPV6 -> InetAddress.getByName(host)
                    HostKind.HOSTNAME -> error("unreachable")
                }
            } catch (error: Exception) {
                return PathProbeResult(
                    pathId = pathId,
                    label = label,
                    boundToNetwork = boundToNetwork,
                    networkLabel = networkLabel,
                    interfaceName = interfaceName,
                    attempted = true,
                    durationMs = elapsedMs(startedNanos),
                    failureKind = FailureKind.OTHER,
                    errorMessage = "Invalid server address",
                    rawDetail = "${error.javaClass.simpleName}: ${error.message.orEmpty()}".take(300),
                )
            }
            addresses = listOf(address)
        }

        var lastFailure: PathProbeResult? = null
        var announcedConnect = false
        for (address in addresses) {
            if (Thread.currentThread().isInterrupted) {
                throw CancellationException("Server connectivity test cancelled")
            }
            if (!announcedConnect) {
                onConnecting?.invoke()
                announcedConnect = true
            }
            val socket = Socket()
            val attemptStart = System.nanoTime()
            try {
                if (bind != null) {
                    try {
                        bind(socket)
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: Exception) {
                        val kind = SocketFailureClassifier.classify(
                            SocketFailureSignal(
                                exceptionType = error.javaClass.simpleName,
                                message = error.message,
                                phase = TcpPhase.BIND,
                                boundToNetwork = boundToNetwork,
                            ),
                        )
                        return failureResult(
                            pathId, label, boundToNetwork, networkLabel, interfaceName,
                            startedNanos = attemptStart,
                            preparedNanos = System.nanoTime(),
                            kind = kind,
                            error = error,
                            message = friendlyErrorMessage(kind, error),
                            resolvedAddress = address.hostAddress,
                        )
                    }
                }
                socket.soTimeout = timeoutMs
                socket.connect(InetSocketAddress(address, port), timeoutMs)
                val duration = elapsedMs(attemptStart)
                return PathProbeResult(
                    pathId = pathId,
                    label = label,
                    boundToNetwork = boundToNetwork,
                    networkLabel = networkLabel,
                    interfaceName = interfaceName,
                    attempted = true,
                    resolvedAddress = address.hostAddress,
                    success = true,
                    durationMs = duration,
                    localAddress = safeLocalAddress(socket),
                )
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                val kind = SocketFailureClassifier.classify(
                    SocketFailureSignal(
                        exceptionType = error.javaClass.simpleName,
                        message = error.message,
                        phase = TcpPhase.CONNECT,
                        boundToNetwork = boundToNetwork,
                    ),
                )
                val duration = elapsedMs(attemptStart)
                lastFailure = PathProbeResult(
                    pathId = pathId,
                    label = label,
                    boundToNetwork = boundToNetwork,
                    networkLabel = networkLabel,
                    interfaceName = interfaceName,
                    attempted = true,
                    resolvedAddress = address.hostAddress,
                    success = false,
                    durationMs = duration,
                    localAddress = safeLocalAddress(socket),
                    failureKind = kind,
                    errorMessage = friendlyErrorMessage(kind, error),
                    rawDetail = "${error.javaClass.simpleName}: ${error.message.orEmpty()}".take(300),
                )
                if (kind == FailureKind.PERMISSION_DENIED) break
            } finally {
                runCatching { socket.close() }
            }
        }
        return lastFailure ?: PathProbeResult(
            pathId = pathId,
            label = label,
            boundToNetwork = boundToNetwork,
            networkLabel = networkLabel,
            interfaceName = interfaceName,
            attempted = true,
            durationMs = elapsedMs(startedNanos),
            failureKind = FailureKind.OTHER,
            errorMessage = "No address could be tested",
        )
    }

    private fun failureResult(
        pathId: String,
        label: String,
        boundToNetwork: Boolean,
        networkLabel: String?,
        interfaceName: String?,
        startedNanos: Long,
        preparedNanos: Long,
        kind: FailureKind,
        error: Exception,
        message: String,
        resolvedAddress: String?,
    ): PathProbeResult = PathProbeResult(
        pathId = pathId,
        label = label,
        boundToNetwork = boundToNetwork,
        networkLabel = networkLabel,
        interfaceName = interfaceName,
        attempted = true,
        resolvedAddress = resolvedAddress,
        dnsFailure = kind == FailureKind.DNS_FAILURE,
        success = false,
        durationMs = ((preparedNanos - startedNanos) / 1_000_000L).coerceAtLeast(0L),
        failureKind = kind,
        errorMessage = message,
        rawDetail = "${error.javaClass.simpleName}: ${error.message.orEmpty()}".take(300),
    )

    private fun parseIpv4Bytes(host: String): ByteArray {
        val parts = host.split('.')
        require(parts.size == 4) { "Invalid IPv4 literal" }
        return ByteArray(4) { index -> parts[index].toInt().toByte() }
    }

    private fun safeLocalAddress(socket: Socket): String? = try {
        socket.localSocketAddress?.toString()
    } catch (_: Exception) {
        null
    }

    private fun elapsedMs(startedNanos: Long): Long =
        ((System.nanoTime() - startedNanos) / 1_000_000L).coerceAtLeast(0L)

    private fun friendlyErrorMessage(kind: FailureKind, error: Exception): String = when (kind) {
        FailureKind.TIMEOUT -> "Connection timed out"
        FailureKind.REFUSED -> "Connection refused"
        FailureKind.UNREACHABLE -> "Host or network unreachable"
        FailureKind.NETWORK_DOWN -> "Network is down"
        FailureKind.NETWORK_UNAVAILABLE -> "Network unavailable"
        FailureKind.PERMISSION_DENIED -> "Permission or platform restriction"
        FailureKind.BIND_FAILED -> "Could not bind socket to the selected network"
        FailureKind.DNS_FAILURE -> "DNS resolution failed"
        FailureKind.RESET -> "Connection reset"
        FailureKind.OTHER -> error.message ?: error.javaClass.simpleName
    }

    private companion object {
        const val MAX_ADDRESS_ATTEMPTS = 4
    }
}
