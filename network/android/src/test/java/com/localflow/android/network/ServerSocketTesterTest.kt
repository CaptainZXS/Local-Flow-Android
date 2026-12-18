package com.localflow.android.network

import com.localflow.android.model.FailureKind
import com.localflow.android.model.HostKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket
import java.net.UnknownHostException

class ServerSocketTesterTest {
    private val tester = ServerSocketTester(Dispatchers.IO)

    @Test
    fun reachesRealLocalTcpServerOverIpv4() = runTest {
        val server = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        try {
            val result = tester.testPath(
                pathId = "default",
                label = "Default network",
                host = "127.0.0.1",
                hostKind = HostKind.IPV4,
                port = server.localPort,
                timeoutMs = 2000,
                boundToNetwork = false,
                networkLabel = "test",
                interfaceName = null,
                resolve = { error("Literal IPv4 must not resolve") },
            )
            assertTrue(result.attempted)
            assertTrue(result.success)
            assertNotNull(result.durationMs)
            assertNotNull(result.localAddress)
            assertEquals("127.0.0.1", result.resolvedAddress)
            assertNull(result.failureKind)
        } finally {
            server.close()
        }
    }

    @Test
    fun resolvesHostnameAndConnectsToLocalServer() = runTest {
        val server = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        try {
            var resolvedHost: String? = null
            val result = tester.testPath(
                pathId = "default",
                label = "Default network",
                host = "localhost",
                hostKind = HostKind.HOSTNAME,
                port = server.localPort,
                timeoutMs = 2000,
                boundToNetwork = false,
                networkLabel = "test",
                interfaceName = null,
                resolve = { name ->
                    resolvedHost = name
                    InetAddress.getAllByName(name).toList()
                },
            )
            assertEquals("localhost", resolvedHost)
            assertTrue(result.success)
            assertNotNull(result.resolvedAddress)
            assertFalse(result.dnsFailure)
        } finally {
            server.close()
        }
    }

    @Test
    fun reportsConnectionRefusedForClosedPort() = runTest {
        val probe = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
        val closedPort = probe.localPort
        probe.close()
        val result = tester.testPath(
            pathId = "default",
            label = "Default network",
            host = "127.0.0.1",
            hostKind = HostKind.IPV4,
            port = closedPort,
            timeoutMs = 1000,
            boundToNetwork = false,
            networkLabel = "test",
            interfaceName = null,
            resolve = { error("Literal IPv4 must not resolve") },
        )
        assertTrue(result.attempted)
        assertFalse(result.success)
        assertEquals(FailureKind.REFUSED, result.failureKind)
        assertEquals("Connection refused", result.errorMessage)
        assertNotNull(result.durationMs)
    }

    @Test
    fun reportsDnsFailureWithoutTouchingSocket() = runTest {
        val result = tester.testPath(
            pathId = "default",
            label = "Default network",
            host = "missing.invalid",
            hostKind = HostKind.HOSTNAME,
            port = 8096,
            timeoutMs = 1000,
            boundToNetwork = false,
            networkLabel = "test",
            interfaceName = null,
            resolve = { throw UnknownHostException(it) },
        )
        assertTrue(result.attempted)
        assertFalse(result.success)
        assertTrue(result.dnsFailure)
        assertEquals(FailureKind.DNS_FAILURE, result.failureKind)
        assertTrue(result.errorMessage!!.contains("DNS resolution failed"))
    }

    @Test
    fun bindFailureIsClassifiedSeparatelyAndNeverConnects() = runTest {
        val server = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        try {
            val result = tester.testPath(
                pathId = "wifi",
                label = "Wi-Fi",
                host = "127.0.0.1",
                hostKind = HostKind.IPV4,
                port = server.localPort,
                timeoutMs = 1000,
                boundToNetwork = true,
                networkLabel = "Wi-Fi",
                interfaceName = "wlan0",
                resolve = { error("Literal IPv4 must not resolve") },
                bind = { throw SecurityException("Permission denied") },
            )
            assertTrue(result.attempted)
            assertFalse(result.success)
            assertEquals(FailureKind.PERMISSION_DENIED, result.failureKind)
            assertEquals("127.0.0.1", result.resolvedAddress)
        } finally {
            server.close()
        }
    }

    @Test
    fun unavailablePathIsNotAttempted() = runTest {
        val result = tester.testPath(
            pathId = "wifi",
            label = "Wi-Fi",
            host = "127.0.0.1",
            hostKind = HostKind.IPV4,
            port = 8096,
            timeoutMs = 1000,
            boundToNetwork = true,
            networkLabel = "Wi-Fi",
            interfaceName = null,
            available = false,
            unavailableNote = "No usable Wi-Fi network",
            resolve = { error("Must not resolve") },
        )
        assertFalse(result.available)
        assertFalse(result.attempted)
        assertFalse(result.success)
        assertEquals(FailureKind.NETWORK_UNAVAILABLE, result.failureKind)
        assertEquals(listOf("No usable Wi-Fi network"), result.notes)
    }

    @Test
    fun progressCallbacksFireForResolutionAndConnect() = runTest {
        val server = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        try {
            val events = mutableListOf<String>()
            val result = tester.testPath(
                pathId = "default",
                label = "Default network",
                host = "localhost",
                hostKind = HostKind.HOSTNAME,
                port = server.localPort,
                timeoutMs = 2000,
                boundToNetwork = false,
                networkLabel = "test",
                interfaceName = null,
                resolve = { InetAddress.getAllByName(it).toList() },
                onResolving = { events += "resolve" },
                onConnecting = { events += "connect" },
            )
            assertTrue(result.success)
            assertEquals(listOf("resolve", "connect"), events)
        } finally {
            server.close()
        }
    }
}
