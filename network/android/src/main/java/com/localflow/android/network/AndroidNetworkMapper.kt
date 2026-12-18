package com.localflow.android.network

import android.net.LinkProperties
import android.net.NetworkCapabilities
import android.net.RouteInfo
import android.net.wifi.WifiInfo
import android.os.Build
import com.localflow.android.model.NetworkCapabilitiesModel
import com.localflow.android.model.NetworkRoute
import com.localflow.android.model.NetworkTransport
import com.localflow.android.model.WifiLinkInfo
import java.net.Inet4Address
import java.net.Inet6Address

/** Pure mapping from Android public networking objects to LocalFlow domain models. */
object AndroidNetworkMapper {
    fun mapTransports(capabilities: NetworkCapabilities): List<NetworkTransport> {
        val transports = mutableListOf<NetworkTransport>()
        if (capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) transports += NetworkTransport.VPN
        if (capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) transports += NetworkTransport.WIFI
        if (capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) transports += NetworkTransport.ETHERNET
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_USB)
        ) {
            transports += NetworkTransport.USB
        }
        if (capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) transports += NetworkTransport.CELLULAR
        if (capabilities.hasTransport(NetworkCapabilities.TRANSPORT_BLUETOOTH)) transports += NetworkTransport.BLUETOOTH
        if (Build.VERSION.SDK_INT >= 35 && capabilities.hasTransport(NetworkCapabilities.TRANSPORT_SATELLITE)) {
            transports += NetworkTransport.SATELLITE
        }
        if (capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI_AWARE)) transports += NetworkTransport.WIFI_AWARE
        if (capabilities.hasTransport(NetworkCapabilities.TRANSPORT_LOWPAN)) transports += NetworkTransport.LOWPAN
        if (Build.VERSION.SDK_INT >= 33 && capabilities.hasTransport(NetworkCapabilities.TRANSPORT_THREAD)) {
            transports += NetworkTransport.THREAD
        }
        if (transports.isEmpty()) transports += NetworkTransport.OTHER
        return transports.sortedBy { it.rank }
    }

    fun primaryTransport(transports: List<NetworkTransport>): NetworkTransport =
        transports.firstOrNull { it == NetworkTransport.VPN }
            ?: transports.minByOrNull { it.rank }
            ?: NetworkTransport.OTHER

    fun mapCapabilities(capabilities: NetworkCapabilities): NetworkCapabilitiesModel =
        NetworkCapabilitiesModel(
            internet = capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET),
            validated = capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED),
            notMetered = capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED),
            notRoaming = capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_ROAMING),
            notSuspended = capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_SUSPENDED),
            foreground = capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_FOREGROUND),
            localNetwork = Build.VERSION.SDK_INT >= 35 &&
                capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_LOCAL_NETWORK),
            vpn = capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN),
            notRestricted = capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_RESTRICTED),
            trusted = capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_TRUSTED),
        )

    data class AddressSnapshot(
        val ipv4: List<String>,
        val ipv6: List<String>,
        val routes: List<NetworkRoute>,
        val dns: List<String>,
        val domains: String?,
        val mtu: Int?,
        val privateDnsActive: Boolean,
        val privateDnsServerName: String?,
        val httpProxy: String?,
        val dhcpServerAddress: String?,
        val interfaceName: String?,
    )

    fun mapLinkProperties(linkProperties: LinkProperties?): AddressSnapshot {
        if (linkProperties == null) {
            return AddressSnapshot(
                ipv4 = emptyList(), ipv6 = emptyList(), routes = emptyList(), dns = emptyList(),
                domains = null, mtu = null, privateDnsActive = false, privateDnsServerName = null,
                httpProxy = null, dhcpServerAddress = null, interfaceName = null,
            )
        }
        val ipv4 = mutableListOf<String>()
        val ipv6 = mutableListOf<String>()
        linkProperties.linkAddresses.forEach { linkAddress ->
            val address = linkAddress.address
            val formatted = "${address.hostAddress}/${linkAddress.prefixLength}"
            when (address) {
                is Inet4Address -> ipv4 += formatted
                is Inet6Address -> ipv6 += formatted
            }
        }
        val routes = linkProperties.routes.map { route -> mapRoute(route) }
        val dns = linkProperties.dnsServers.mapNotNull { it.hostAddress }
        val proxy = linkProperties.httpProxy?.let { info ->
            val host = info.host ?: "proxy"
            "${host}:${info.port}"
        }
        val dhcp = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            linkProperties.dhcpServerAddress?.hostAddress
        } else {
            null
        }
        return AddressSnapshot(
            ipv4 = ipv4,
            ipv6 = ipv6,
            routes = routes,
            dns = dns,
            domains = linkProperties.domains?.takeIf { it.isNotBlank() },
            mtu = linkProperties.mtu.takeIf { it > 0 },
            privateDnsActive = linkProperties.isPrivateDnsActive,
            privateDnsServerName = linkProperties.privateDnsServerName,
            httpProxy = proxy,
            dhcpServerAddress = dhcp,
            interfaceName = linkProperties.interfaceName,
        )
    }

    private fun mapRoute(route: RouteInfo): NetworkRoute = NetworkRoute(
        destination = route.destination?.toString() ?: "unknown",
        gateway = route.gateway?.hostAddress,
        interfaceName = route.`interface`,
        isDefault = route.isDefaultRoute,
    )

    /** Permission-free Wi-Fi link data only. SSID, BSSID, MAC, and location data are never read. */
    @Suppress("DEPRECATION")
    fun mapWifiInfo(info: WifiInfo?, isWifi: Boolean): WifiLinkInfo? {
        if (!isWifi || info == null) return null
        val linkSpeed = info.linkSpeed.takeIf { it > 0 && it != WifiInfo.LINK_SPEED_UNKNOWN }
        val frequency = info.frequency.takeIf { it > 0 }
        val rssi = info.rssi.takeIf { it in -127..0 && it != 0 }
        val standard = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) wifiStandardLabel(info.wifiStandard) else null
        val rx = info.rxLinkSpeedMbps.takeIf { it > 0 }
        val tx = info.txLinkSpeedMbps.takeIf { it > 0 }
        return WifiLinkInfo(
            linkSpeedMbps = linkSpeed,
            frequencyMhz = frequency,
            rssiDbm = rssi,
            standardLabel = standard,
            rxLinkSpeedMbps = rx,
            txLinkSpeedMbps = tx,
        )
    }

    fun wifiStandardLabel(standard: Int): String? = when (standard) {
        0 -> null // unknown
        1 -> "802.11a/b/g (legacy)"
        4 -> "Wi-Fi 4 (802.11n)"
        5 -> "Wi-Fi 5 (802.11ac)"
        6 -> "Wi-Fi 6 (802.11ax)"
        7 -> "Wi-Fi 7 (802.11be)"
        else -> "Wi-Fi standard $standard"
    }
}
