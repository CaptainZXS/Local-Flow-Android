package com.localflow.android.feature.network

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.localflow.android.common.TimeFormatter
import com.localflow.android.designsystem.LfBadge
import com.localflow.android.designsystem.LfBanner
import com.localflow.android.designsystem.LfBannerKind
import com.localflow.android.designsystem.LfCard
import com.localflow.android.designsystem.LfEmptyState
import com.localflow.android.designsystem.LfIconButton
import com.localflow.android.designsystem.LfInfoRow
import com.localflow.android.designsystem.LfLoadingState
import com.localflow.android.designsystem.LfMonoFamily
import com.localflow.android.designsystem.LfPalette
import com.localflow.android.designsystem.LfScreenHeader
import com.localflow.android.designsystem.LfSectionHeader
import com.localflow.android.designsystem.LfTabs
import com.localflow.android.designsystem.R
import com.localflow.android.model.EngineView
import com.localflow.android.model.NetworkTransport
import com.localflow.android.model.ObservedNetwork
import com.localflow.android.model.VpnObservation

@Composable
fun NetworkScreen(
    selectedTab: Int,
    onTabSelected: (Int) -> Unit,
    viewModel: NetworkViewModel = hiltViewModel(),
) {
    val view by viewModel.view.collectAsStateWithLifecycle()
    val tab = selectedTab.coerceIn(0, 1)
    Box(modifier = Modifier.fillMaxSize().background(LfPalette.Background)) {
        if (view.isLoading) {
            LfLoadingState(modifier = Modifier.align(Alignment.Center), label = "Observing network state…")
            return@Box
        }
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            LfScreenHeader(
                title = "Network",
                subtitle = if (tab == 0) "Live ConnectivityManager snapshot of observed networks" else "VPN transport detection from Android network capabilities",
                actions = {
                    LfIconButton(
                        icon = painterResource(R.drawable.ic_refresh),
                        contentDescription = "Refresh network state",
                        onClick = viewModel::refresh,
                        enabled = !view.isRefreshing,
                    )
                },
            )
            LfTabs(
                tabs = listOf("Network Adapters", "VPN Detection"),
                selectedIndex = tab,
                onSelect = onTabSelected,
            )
            if (tab == 0) {
                NetworkAdaptersTab(view, onRefresh = viewModel::refresh)
            } else {
                VpnDetectionTab(view, onRefresh = viewModel::refresh)
            }
            Text(
                text = "Last updated ${view.lastUpdatedLabel} · network state is observed at runtime and never persisted.",
                style = MaterialTheme.typography.bodySmall,
                color = LfPalette.FaintText,
                modifier = Modifier.padding(bottom = 10.dp),
            )
        }
    }
}

@Composable
private fun NetworkAdaptersTab(view: EngineView, onRefresh: () -> Unit) {
    val network = view.network
    LfBanner(
        text = "Fields come directly from ConnectivityManager callbacks, NetworkCapabilities, and LinkProperties. Android does not expose peer device names or other apps' sockets. SSID, BSSID, MAC address, and location are never requested.",
        kind = LfBannerKind.INFO,
        title = "Live Android network state",
    )
    val networkError = network.error
    if (networkError != null) {
        LfBanner(text = networkError, kind = LfBannerKind.WARNING)
    }
    if (network.networks.isEmpty()) {
        LfCard(modifier = Modifier.fillMaxWidth()) {
            LfEmptyState(
                title = "No networks observed",
                message = if (network.isObserved) {
                    "Android reports no active networks right now. Connect to Wi-Fi, Ethernet, or cellular and LocalFlow will update through its registered callbacks."
                } else {
                    "LocalFlow has not received a ConnectivityManager callback yet. Refresh or wait a moment."
                },
                actionLabel = "Refresh",
                onAction = onRefresh,
            )
        }
        return
    }
    Text(
        text = "${network.networks.size} network(s) observed · ${network.networks.count { it.isVpn }} VPN transport · " +
            "${network.networks.count { it.isDefault }} default",
        style = MaterialTheme.typography.bodySmall,
        color = LfPalette.MutedText,
    )
    network.networks.forEach { observed ->
        NetworkAdapterCard(observed)
    }
}

@Composable
private fun NetworkAdapterCard(observed: ObservedNetwork) {
    LfCard(modifier = Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = observed.label,
                style = MaterialTheme.typography.titleMedium,
                color = LfPalette.MainText,
                modifier = Modifier.weight(1f),
            )
            if (observed.isDefault) {
                LfBadge("DEFAULT", LfPalette.PrimaryBlue, modifier = Modifier.padding(start = 4.dp))
            }
            if (observed.isVpn) {
                LfBadge("VPN", LfPalette.Purple, modifier = Modifier.padding(start = 4.dp))
            }
        }
        Spacer(Modifier.height(6.dp))
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            observed.transports.forEach { transport ->
                LfBadge(
                    text = transport.label.uppercase(),
                    color = if (transport == NetworkTransport.VPN) LfPalette.Purple else LfPalette.MutedText,
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            val caps = observed.capabilities
            if (caps.internet) LfBadge("INTERNET", LfPalette.PrimaryBlue)
            if (caps.validated) LfBadge("VALIDATED", LfPalette.Success)
            LfBadge(if (caps.notMetered) "NOT METERED" else "METERED", if (caps.notMetered) LfPalette.Cyan else LfPalette.Warning)
            LfBadge(if (caps.notRoaming) "NOT ROAMING" else "ROAMING", if (caps.notRoaming) LfPalette.MutedText else LfPalette.Warning)
            if (caps.foreground) LfBadge("FOREGROUND", LfPalette.MutedText)
            if (caps.notSuspended) LfBadge("NOT SUSPENDED", LfPalette.MutedText)
            if (caps.localNetwork) LfBadge("LOCAL NETWORK", LfPalette.Cyan)
            if (caps.trusted) LfBadge("TRUSTED", LfPalette.MutedText)
            if (!caps.notRestricted) LfBadge("RESTRICTED", LfPalette.Warning)
        }
        Spacer(Modifier.height(8.dp))
        LfInfoRow("Interface", observed.interfaceName ?: "Not reported", monospace = observed.interfaceName != null)
        LfInfoRow(
            "IPv4 addresses",
            if (observed.ipv4Addresses.isEmpty()) "None reported" else observed.ipv4Addresses.joinToString(", "),
            monospace = observed.ipv4Addresses.isNotEmpty(),
        )
        LfInfoRow(
            "IPv6 addresses",
            if (observed.ipv6Addresses.isEmpty()) "None reported" else observed.ipv6Addresses.joinToString(", "),
            monospace = observed.ipv6Addresses.isNotEmpty(),
        )
        val defaultGateway = observed.routes.firstOrNull { it.isDefault }?.gateway
        LfInfoRow("Default gateway", defaultGateway ?: "Not reported", monospace = defaultGateway != null)
        LfInfoRow(
            "DNS servers",
            if (observed.dnsServers.isEmpty()) "None reported" else observed.dnsServers.joinToString(", "),
            monospace = observed.dnsServers.isNotEmpty(),
        )
        observed.routes.forEach { route ->
            LfInfoRow(
                "Route",
                "${route.destination}${route.gateway?.let { " via $it" }.orEmpty()} · ${route.interfaceName ?: "?"}" +
                    if (route.isDefault) " · default" else "",
                monospace = true,
            )
        }
        LfInfoRow("MTU", observed.mtu?.toString() ?: "Not reported")
        LfInfoRow(
            "Private DNS",
            when {
                !observed.privateDnsActive -> "Inactive"
                observed.privateDnsServerName != null -> "Active · ${observed.privateDnsServerName}"
                else -> "Active · automatic"
            },
        )
        observed.domains?.let { domains -> LfInfoRow("Domains", domains) }
        observed.dhcpServerAddress?.let { dhcp -> LfInfoRow("DHCP server", dhcp, monospace = true) }
        observed.httpProxy?.let { proxy -> LfInfoRow("HTTP proxy", proxy, monospace = true) }

        observed.wifi?.let { wifi ->
            Spacer(Modifier.height(8.dp))
            LfSectionHeader(
                title = "Wi-Fi link",
                subtitle = "Permission-free link data only. SSID, BSSID, MAC, and location are not read.",
            )
            Spacer(Modifier.height(6.dp))
            wifi.standardLabel?.let { LfInfoRow("Standard", it) }
            LfInfoRow("Link speed", wifi.linkSpeedMbps?.let { "$it Mbps" } ?: "Not reported")
            LfInfoRow(
                "Frequency",
                wifi.frequencyMhz?.let { mhz ->
                    if (mhz >= 1000) "${mhz} MHz (${"%.2f".format(mhz / 1000.0)} GHz)" else "$mhz MHz"
                } ?: "Not reported",
            )
            LfInfoRow("Signal", wifi.rssiDbm?.let { "$it dBm" } ?: "Not reported")
            if (wifi.rxLinkSpeedMbps != null || wifi.txLinkSpeedMbps != null) {
                LfInfoRow(
                    "Rx / Tx link speed",
                    "${wifi.rxLinkSpeedMbps?.let { "$it Mbps" } ?: "?"} / ${wifi.txLinkSpeedMbps?.let { "$it Mbps" } ?: "?"}",
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = "Observed at ${TimeFormatter.formatTimeOfDay(observed.observedAtEpochMs)}",
            style = MaterialTheme.typography.labelSmall,
            color = LfPalette.FaintText,
        )
    }
}

@Composable
private fun VpnDetectionTab(view: EngineView, onRefresh: () -> Unit) {
    val vpn = view.vpn
    LfCard(modifier = Modifier.fillMaxWidth(), highlighted = vpn.vpnTransportObserved) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .padding(end = 10.dp),
            ) {
                androidx.compose.material3.Icon(
                    painter = painterResource(R.drawable.ic_nav_vpn),
                    contentDescription = null,
                    tint = if (vpn.vpnTransportObserved) LfPalette.Purple else LfPalette.MutedText,
                    modifier = Modifier.width(28.dp).height(28.dp),
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (vpn.vpnTransportObserved) "VPN transport observed" else "No active VPN network detected",
                    style = MaterialTheme.typography.titleLarge,
                    color = LfPalette.MainText,
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    text = vpn.summary,
                    style = MaterialTheme.typography.bodySmall,
                    color = LfPalette.MutedText,
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            LfBadge(
                text = if (vpn.vpnTransportObserved) "VPN TRANSPORT DETECTED" else "NO VPN TRANSPORT",
                color = if (vpn.vpnTransportObserved) LfPalette.Purple else LfPalette.Success,
            )
            LfBadge(
                text = if (vpn.defaultNetworkIsVpn) "DEFAULT IS VPN" else "DEFAULT IS NOT VPN",
                color = if (vpn.defaultNetworkIsVpn) LfPalette.Purple else LfPalette.MutedText,
            )
            val runtime = view.vpnRuntime
            LfBadge(
                text = when {
                    runtime.session.isActive -> "LOCALFLOW VPN: ${runtime.sessionLabel.uppercase()}"
                    runtime.profileConfigured -> "LOCALFLOW VPN: ${runtime.sessionLabel.uppercase()}"
                    else -> "LOCALFLOW VPN: NOT CONFIGURED"
                },
                color = when {
                    runtime.session == com.localflow.android.model.VpnSessionState.ESTABLISHED -> LfPalette.Success
                    runtime.session.isActive -> LfPalette.Cyan
                    runtime.session == com.localflow.android.model.VpnSessionState.BLOCKED_OR_FAILED -> LfPalette.Danger
                    else -> LfPalette.MutedText
                },
            )
        }
        Spacer(Modifier.height(10.dp))
        LfInfoRow("Default network", vpn.defaultTransportLabel)
        LfInfoRow("VPN networks observed", vpn.vpnNetworkCount.toString())
        LfInfoRow("Owner category", vpn.owner.label)
        LfInfoRow("LocalFlow VPN Mode", view.operatingMode.displayName)
        LfInfoRow("LocalFlow VPN session", view.vpnRuntime.sessionLabel)
        LfInfoRow("LocalFlow VPN upstream", view.vpnRuntime.upstreamLabel)
        LfInfoRow("LocalFlow interface plan", view.vpnRuntime.planLabel)
        LfInfoRow("LocalFlow profile", if (view.vpnRuntime.profileConfigured) "Saved encrypted (WireGuard)" else "Not configured")
        view.vpnRuntime.lastError?.let { error ->
            LfInfoRow("LocalFlow VPN last error", error, valueColor = LfPalette.Warning)
        }
        LfInfoRow("Observed", TimeFormatter.formatTimeOfDay(vpn.observedAtEpochMs))
    }

    val vpnNetworks = view.network.networks.filter { it.isVpn }
    if (vpnNetworks.isNotEmpty()) {
        LfCard(modifier = Modifier.fillMaxWidth()) {
            LfSectionHeader(
                title = "Observed VPN networks",
                subtitle = "Android reports transport capabilities only; provider identity is not exposed",
            )
            Spacer(Modifier.height(8.dp))
            vpnNetworks.forEach { observed ->
                Text(
                    text = observed.label + if (observed.isDefault) " · default" else "",
                    style = MaterialTheme.typography.titleSmall,
                    color = LfPalette.MainText,
                )
                LfInfoRow("Interface", observed.interfaceName ?: "Not reported", monospace = observed.interfaceName != null)
                LfInfoRow(
                    "IPv4 addresses",
                    if (observed.ipv4Addresses.isEmpty()) "None reported" else observed.ipv4Addresses.joinToString(", "),
                    monospace = observed.ipv4Addresses.isNotEmpty(),
                )
                LfInfoRow(
                    "Transports",
                    observed.transports.joinToString(" + ") { it.label },
                )
                Spacer(Modifier.height(8.dp))
            }
        }
    }

    LfCard(modifier = Modifier.fillMaxWidth()) {
        LfSectionHeader(
            title = "What Android exposes and what LocalFlow will not guess",
            subtitle = "Honest limits of VPN detection for ordinary apps",
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = "Android reports whether a network uses the VPN transport. LocalFlow reports that signal, whether it is the system default network, and the VPN network count. For any VPN other than LocalFlow's own WireGuard session, Android does not expose the provider identity, so LocalFlow shows 'VPN detected — provider unknown.' It never guesses a provider from package names, interface names, or installed apps.",
            style = MaterialTheme.typography.bodySmall,
            color = LfPalette.MainText,
        )
        Spacer(Modifier.height(8.dp))
        vpn.limitations.forEach { limitation ->
            Row(modifier = Modifier.padding(vertical = 3.dp), verticalAlignment = Alignment.Top) {
                Text("•", style = MaterialTheme.typography.bodySmall, color = LfPalette.Cyan)
                Spacer(Modifier.width(7.dp))
                Text(
                    text = limitation,
                    style = MaterialTheme.typography.bodySmall,
                    color = LfPalette.MutedText,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }

    LfBanner(
        text = "If no VPN transport is observed, that does not prove no VPN is installed or connected for other apps. For LocalFlow's own VPN, LocalFlow reports only its own session and interface plan; it cannot verify another app's packets. For any other VPN, LocalFlow cannot verify or change its split-tunnel list, routes, or kill switch.",
        kind = LfBannerKind.WARNING,
        title = "Detection is not enforcement",
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        com.localflow.android.designsystem.LfSecondaryButton(text = "Refresh network state", onClick = onRefresh)
    }
}

@Suppress("unused")
private fun vpnSummaryUnused(vpn: VpnObservation): String = vpn.summary

@Suppress("unused")
private fun monoUnused(): String = ""

@Suppress("unused")
private val unusedMono = LfMonoFamily
