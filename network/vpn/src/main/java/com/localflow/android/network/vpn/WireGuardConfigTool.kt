package com.localflow.android.network.vpn

import com.localflow.android.model.VpnProfileSummary
import com.wireguard.config.BadConfigException
import com.wireguard.config.Config
import com.wireguard.config.InetNetwork
import com.wireguard.config.Interface
import java.io.BufferedReader
import java.io.StringReader
import java.net.Inet4Address
import java.net.Inet6Address

/**
 * Pure validation and Android-interface-plan translation for a WireGuard configuration.
 *
 * Security rules (documented in docs/VPN_ARCHITECTURE.md and docs/adr/0010):
 *  - the configuration is a standard WireGuard [Interface]/[Peer] file parsed by the official
 *    library; LocalFlow never invents attributes or decrypts a proprietary provider profile;
 *  - LocalFlow requires exactly one peer with a default IPv4 route (0.0.0.0/0), matching the
 *    fail-closed single-peer shape the WireGuard backend guarantees; multi-peer policy routing
 *    is rejected rather than silently leaking;
 *  - per-app lists must be empty in the imported profile: LocalFlow is the sole owner of
 *    AllowedApplications/DisallowedApplications and compiles them from its own saved policies;
 *  - an IPv6 interface address and an IPv6 default route must be configured together, so
 *    IPv6 traffic is either deliberately tunneled or deliberately left without an interface;
 *  - error messages never echo private keys, raw configuration lines, or parse text.
 */
object WireGuardConfigTool {
    const val MAX_PROFILE_CHARS = 64 * 1024
    const val MIN_MTU = 576
    const val MAX_MTU = 65535
    const val DEFAULT_MTU = 1280

    sealed interface ParseResult {
        data class Valid(val config: Config, val summary: VpnProfileSummary) : ParseResult
        data class Invalid(val message: String) : ParseResult
    }

    /** Validates [text] and builds a non-secret profile summary. Never logs the input. */
    fun parse(text: String, nowEpochMs: Long = System.currentTimeMillis()): ParseResult {
        if (text.isBlank()) {
            return ParseResult.Invalid("The WireGuard configuration is empty. Paste the full [Interface] and [Peer] text.")
        }
        if (text.length > MAX_PROFILE_CHARS) {
            return ParseResult.Invalid("The WireGuard configuration is too large (limit $MAX_PROFILE_CHARS characters).")
        }
        val config = try {
            Config.parse(BufferedReader(StringReader(text)))
        } catch (e: BadConfigException) {
            return ParseResult.Invalid("Invalid WireGuard configuration (${describe(e)}). Check the [Interface] and [Peer] fields.")
        } catch (e: Exception) {
            return ParseResult.Invalid("The WireGuard configuration could not be parsed.")
        }
        return validateParsed(config, nowEpochMs)
    }

    private fun validateParsed(config: Config, nowEpochMs: Long): ParseResult {
        val iface = config.getInterface()
        val errors = mutableListOf<String>()
        if (iface.addresses.isEmpty()) errors += "Interface needs at least one Address."
        if (iface.dnsServers.isEmpty()) {
            errors += "Interface needs at least one DNS server so DNS queries do not fall back to the underlying network."
        }
        if (iface.includedApplications.isNotEmpty() || iface.excludedApplications.isNotEmpty()) {
            errors += "Remove IncludedApplications/ExcludedApplications from the profile; LocalFlow manages per-app routing from its own saved policies."
        }
        iface.mtu.orElse(null)?.let { mtu ->
            if (mtu < MIN_MTU || mtu > MAX_MTU) errors += "MTU must be between $MIN_MTU and $MAX_MTU."
        }
        if (iface.listenPort.orElse(null)?.let { it !in 0..65535 } == true) {
            errors += "ListenPort must be between 0 and 65535."
        }
        if (config.peers.size != 1) {
            errors += if (config.peers.isEmpty()) {
                "Exactly one [Peer] with an Endpoint and AllowedIPs = 0.0.0.0/0 is required; none was found."
            } else {
                "Exactly one [Peer] is supported for fail-closed routing; ${config.peers.size} were found. Split routes across multiple peers are not applied."
            }
        }
        val peer = config.peers.singleOrNull()
        if (peer != null) {
            if (peer.endpoint.isEmpty) errors += "The [Peer] needs an Endpoint (host:port)."
            val hasIpv4Default = peer.allowedIps.any { it.isDefaultRoute() && it.address is Inet4Address }
            val hasIpv6Default = peer.allowedIps.any { it.isDefaultRoute() && it.address is Inet6Address }
            if (!hasIpv4Default) errors += "The [Peer] must include AllowedIPs = 0.0.0.0/0; non-default routes are not applied by LocalFlow."
            val hasIpv6Address = iface.addresses.any { it.address is Inet6Address }
            if (hasIpv6Address && !hasIpv6Default) {
                errors += "The profile has an IPv6 interface Address but no ::/0 AllowedIPs route. Add ::/0 or remove the IPv6 Address."
            }
            if (!hasIpv6Address && hasIpv6Default) {
                errors += "The profile has ::/0 AllowedIPs but no IPv6 interface Address. Add an IPv6 Address or remove ::/0."
            }
        }
        if (errors.isNotEmpty()) {
            return ParseResult.Invalid(errors.joinToString(" "))
        }
        val singlePeer = config.peers.single()
        val endpoint = singlePeer.endpoint.get()
        val summary = VpnProfileSummary(
            endpointHost = endpoint.host,
            endpointPort = endpoint.port,
            interfaceAddressCount = iface.addresses.size,
            dnsServerCount = iface.dnsServers.size,
            mtu = iface.mtu.orElse(DEFAULT_MTU),
            peerCount = 1,
            ipv4DefaultRoute = singlePeer.allowedIps.any { it.isDefaultRoute() && it.address is Inet4Address },
            ipv6DefaultRoute = singlePeer.allowedIps.any { it.isDefaultRoute() && it.address is Inet6Address },
            importedAtEpochMs = nowEpochMs,
        )
        return ParseResult.Valid(config, summary)
    }

    private fun InetNetwork.isDefaultRoute(): Boolean = mask == 0

    /**
     * Builds the exact Config handed to the WireGuard backend for one compiled [plan].
     * The profile's key, addresses, DNS, listen port, MTU, and peer are preserved; only the
     * allowed or disallowed application list is added. The WireGuard library itself rejects
     * a config containing both lists, and this function applies one list kind only.
     */
    fun buildManagedConfig(config: Config, plan: com.localflow.android.model.VpnPolicyPlan): Config {
        require(plan.canEstablish) { "Cannot build a managed config from a fatal VPN policy plan." }
        require(plan.explicitPackages.isNotEmpty()) { "A managed config needs a non-empty app list." }
        val iface = config.getInterface()
        val builder = Interface.Builder()
            .setKeyPair(iface.keyPair)
            .addAddresses(iface.addresses)
            .addDnsServers(iface.dnsServers)
            .addDnsSearchDomains(iface.dnsSearchDomains)
        iface.listenPort.ifPresent { builder.setListenPort(it) }
        iface.mtu.ifPresent { builder.setMtu(it) }
        when (plan.scopeKind) {
            com.localflow.android.model.VpnAppScopeKind.DISALLOWED -> builder.excludeApplications(plan.explicitPackages)
            com.localflow.android.model.VpnAppScopeKind.ALLOWED -> builder.includeApplications(plan.explicitPackages)
        }
        val managedInterface = builder.build()
        return Config.Builder()
            .setInterface(managedInterface)
            .addPeers(config.peers)
            .build()
    }

    private fun describe(e: BadConfigException): String =
        "${e.section.name.lowercase()}/${e.location.name.lowercase().ifEmpty { "top" }} ${e.reason.name.lowercase().replace('_', ' ')}"
}
