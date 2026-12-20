package com.localflow.android.network.vpn

import com.localflow.android.model.AppRule
import com.localflow.android.model.NetworkPolicy
import com.localflow.android.model.PackageBaseline
import com.localflow.android.model.TunnelScope
import com.localflow.android.model.VpnPolicy
import com.localflow.android.model.VpnPolicyCompiler
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WireGuardConfigToolTest {
    private val privateKey = "yAnz5TF+lXXJte14tji3zlMNq+hd2rYUIgJBgB3fBmk="
    private val peerKey = "xTIBA5rboUvnH4htodjb6e697QjLERt1NAB4mZqp8Dg="

    private fun config(
        interfaceExtra: String = "DNS = 1.1.1.1\n",
        addresses: String = "Address = 10.0.0.2/32\n",
        peerExtra: String = "",
        peers: Int = 1,
        allowedIps: String = "AllowedIPs = 0.0.0.0/0\n",
        endpoint: String = "Endpoint = vpn.example.test:51820\n",
    ): String = buildString {
        append("[Interface]\n")
        append("PrivateKey = $privateKey\n")
        append(addresses)
        append(interfaceExtra)
        repeat(peers) { index ->
            append("\n[Peer]\n")
            append("PublicKey = $peerKey\n")
            append(if (index == 0) allowedIps.trim() + "\n" else "AllowedIPs = 10.99.0.0/24\n")
            if (index == 0) append(endpoint)
            append(peerExtra)
        }
    }.trim() + "\n"

    @Test
    fun parsesValidSinglePeerDefaultRouteProfile() {
        val result = WireGuardConfigTool.parse(
            config(interfaceExtra = "DNS = 1.1.1.1, 2606:4700:4700::1111\nMTU = 1420\n"),
            nowEpochMs = 1234,
        )
        assertTrue(result is WireGuardConfigTool.ParseResult.Valid)
        val valid = result as WireGuardConfigTool.ParseResult.Valid
        assertEquals("vpn.example.test", valid.summary.endpointHost)
        assertEquals(51820, valid.summary.endpointPort)
        assertEquals(1, valid.summary.interfaceAddressCount)
        assertEquals(2, valid.summary.dnsServerCount)
        assertEquals(1420, valid.summary.mtu)
        assertEquals(1, valid.summary.peerCount)
        assertTrue(valid.summary.ipv4DefaultRoute)
        assertFalse(valid.summary.ipv6DefaultRoute)
        assertEquals(1234, valid.summary.importedAtEpochMs)
        assertEquals("IPv4 full tunnel · IPv6 blocked for tunneled apps", valid.summary.addressFamilyLabel)
        assertTrue(valid.config.getInterface().includedApplications.isEmpty())
        assertTrue(valid.config.getInterface().excludedApplications.isEmpty())
    }

    @Test
    fun supportsDualStackWhenAddressAndRouteBothExist() {
        val result = WireGuardConfigTool.parse(
            config(
                interfaceExtra = "DNS = 1.1.1.1\n",
                addresses = "Address = 10.0.0.2/32, fd00::2/128\n",
                allowedIps = "AllowedIPs = 0.0.0.0/0, ::/0\n",
            ),
        )
        assertTrue(result is WireGuardConfigTool.ParseResult.Valid)
        val summary = (result as WireGuardConfigTool.ParseResult.Valid).summary
        assertTrue(summary.ipv6DefaultRoute)
        assertEquals("IPv4 + IPv6 full tunnel", summary.addressFamilyLabel)
    }

    @Test
    fun rejectsEmptyOversizedAndMalformedProfilesWithoutEchoingSecrets() {
        assertTrue(WireGuardConfigTool.parse("  ") is WireGuardConfigTool.ParseResult.Invalid)
        assertTrue(WireGuardConfigTool.parse("x".repeat(WireGuardConfigTool.MAX_PROFILE_CHARS + 1)) is WireGuardConfigTool.ParseResult.Invalid)

        val malformed = "[Interface]\nPrivateKey = not-a-real-key\nAddress = 10.0.0.2/32\n"
        val result = WireGuardConfigTool.parse(malformed) as WireGuardConfigTool.ParseResult.Invalid
        assertFalse(result.message.contains("not-a-real-key"))
        assertTrue(result.message.contains("Invalid WireGuard configuration"))
    }

    @Test
    fun requiresDnsServerToAvoidUnderlyingDnsFallback() {
        val result = WireGuardConfigTool.parse(config(interfaceExtra = "")) as WireGuardConfigTool.ParseResult.Invalid
        assertTrue(result.message.contains("DNS server"))
    }

    @Test
    fun rejectsProfileThatManagesItsOwnApplicationList() {
        val included = WireGuardConfigTool.parse(
            config(interfaceExtra = "DNS = 1.1.1.1\nIncludedApplications = com.example.app\n"),
        ) as WireGuardConfigTool.ParseResult.Invalid
        assertTrue(included.message.contains("IncludedApplications"))

        val excluded = WireGuardConfigTool.parse(
            config(interfaceExtra = "DNS = 1.1.1.1\nExcludedApplications = com.example.app\n"),
        ) as WireGuardConfigTool.ParseResult.Invalid
        assertTrue(excluded.message.contains("IncludedApplications"))
    }

    @Test
    fun requiresExactlyOnePeerWithDefaultIpv4RouteAndEndpoint() {
        val zeroPeers = WireGuardConfigTool.parse(config(peers = 0)) as WireGuardConfigTool.ParseResult.Invalid
        assertTrue(zeroPeers.message.contains("Exactly one [Peer]"))

        val twoPeers = WireGuardConfigTool.parse(config(peers = 2)) as WireGuardConfigTool.ParseResult.Invalid
        assertTrue(twoPeers.message.contains("Exactly one [Peer]"))

        val splitRoute = WireGuardConfigTool.parse(
            config(allowedIps = "AllowedIPs = 10.0.0.0/8\n"),
        ) as WireGuardConfigTool.ParseResult.Invalid
        assertTrue(splitRoute.message.contains("0.0.0.0/0"))

        val noEndpoint = WireGuardConfigTool.parse(config(endpoint = "")) as WireGuardConfigTool.ParseResult.Invalid
        assertTrue(noEndpoint.message.contains("Endpoint"))
    }

    @Test
    fun rejectsMismatchedIpv6AddressAndRoute() {
        val ipv6AddressNoRoute = WireGuardConfigTool.parse(
            config(addresses = "Address = 10.0.0.2/32, fd00::2/128\n"),
        ) as WireGuardConfigTool.ParseResult.Invalid
        assertTrue(ipv6AddressNoRoute.message.contains("::/0"))

        val ipv6RouteNoAddress = WireGuardConfigTool.parse(
            config(allowedIps = "AllowedIPs = 0.0.0.0/0, ::/0\n"),
        ) as WireGuardConfigTool.ParseResult.Invalid
        assertTrue(ipv6RouteNoAddress.message.contains("IPv6 Address"))
    }

    @Test
    fun rejectsInvalidMtuRange() {
        val low = WireGuardConfigTool.parse(config(interfaceExtra = "DNS = 1.1.1.1\nMTU = 100\n")) as WireGuardConfigTool.ParseResult.Invalid
        assertTrue(low.message.contains("MTU"))
    }

    private fun planFor(scope: TunnelScope, rules: List<Pair<String, VpnPolicy>>, installed: Set<String>): VpnPolicyCompilerTestPlan {
        val compiled = VpnPolicyCompiler.compile(
            VpnPolicyCompiler.Input(
                scope = scope,
                ownPackageName = "com.localflow.android",
                appRules = rules.mapIndexed { index, pair ->
                    AppRule(
                        id = "r$index",
                        name = pair.first,
                        packageName = pair.first,
                        networkPolicy = NetworkPolicy.SYSTEM_DEFAULT,
                        vpnPolicy = pair.second,
                        baseline = PackageBaseline(1, "1.0", 1),
                        createdAtEpochMs = 1,
                        updatedAtEpochMs = 1,
                    )
                },
                installedPackages = installed,
            ),
        )
        return VpnPolicyCompilerTestPlan(compiled)
    }

    private data class VpnPolicyCompilerTestPlan(val plan: com.localflow.android.model.VpnPolicyPlan)

    @Test
    fun buildsDisallowedManagedConfigPreservingProfileFields() {
        val parsed = WireGuardConfigTool.parse(
            config(interfaceExtra = "DNS = 1.1.1.1, 1.0.0.1\nMTU = 1380\nListenPort = 51821\n"),
        ) as WireGuardConfigTool.ParseResult.Valid
        val plan = planFor(
            TunnelScope.ALL_EXCEPT_WI_FI_ONLY,
            listOf("com.example.bypass" to VpnPolicy.BYPASS_VPN, "com.example.default" to VpnPolicy.DEFAULT),
            setOf("com.example.bypass", "com.example.default"),
        ).plan
        val managed = WireGuardConfigTool.buildManagedConfig(parsed.config, plan)
        assertEquals(listOf("com.example.bypass", "com.localflow.android"), managed.getInterface().excludedApplications.toList())
        assertTrue(managed.getInterface().includedApplications.isEmpty())
        assertEquals(parsed.config.getInterface().keyPair, managed.getInterface().keyPair)
        assertEquals(parsed.config.getInterface().addresses, managed.getInterface().addresses)
        assertEquals(parsed.config.getInterface().dnsServers, managed.getInterface().dnsServers)
        assertEquals(parsed.config.getInterface().mtu, managed.getInterface().mtu)
        assertEquals(parsed.config.getInterface().listenPort, managed.getInterface().listenPort)
        assertEquals(parsed.config.peers.map { it.publicKey }, managed.peers.map { it.publicKey })
        assertEquals(parsed.config.peers.single().endpoint, managed.peers.single().endpoint)
        assertEquals(parsed.config.peers.single().allowedIps, managed.peers.single().allowedIps)
        assertTrue(managed.toWgQuickString().contains("ExcludedApplications = com.example.bypass, com.localflow.android"))
        assertFalse(managed.toWgQuickString().contains("IncludedApplications"))
    }

    @Test
    fun buildsAllowedManagedConfigForOnlyThroughApps() {
        val parsed = WireGuardConfigTool.parse(config()) as WireGuardConfigTool.ParseResult.Valid
        val plan = planFor(
            TunnelScope.ONLY_THROUGH_VPN,
            listOf("com.example.browser" to VpnPolicy.THROUGH_VPN, "com.example.other" to VpnPolicy.DEFAULT),
            setOf("com.example.browser", "com.example.other"),
        ).plan
        assertTrue(plan.canEstablish)
        val managed = WireGuardConfigTool.buildManagedConfig(parsed.config, plan)
        assertEquals(listOf("com.example.browser"), managed.getInterface().includedApplications.toList())
        assertTrue(managed.getInterface().excludedApplications.isEmpty())
        assertTrue(managed.toWgQuickString().contains("IncludedApplications = com.example.browser"))
    }

    @Test
    fun refusesFatalOrEmptyPlans() {
        val parsed = WireGuardConfigTool.parse(config()) as WireGuardConfigTool.ParseResult.Valid
        val plan = planFor(
            TunnelScope.ONLY_THROUGH_VPN,
            listOf("com.example.only-bypass" to VpnPolicy.BYPASS_VPN),
            setOf("com.example.only-bypass"),
        ).plan
        assertFalse(plan.canEstablish)
        var threw = false
        try {
            WireGuardConfigTool.buildManagedConfig(parsed.config, plan)
        } catch (e: IllegalArgumentException) {
            threw = true
        }
        assertTrue(threw)
    }
}
