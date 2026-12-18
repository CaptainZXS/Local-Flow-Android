package com.localflow.android.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiInfo
import android.util.Log
import com.localflow.android.data.platform.NetworkObservationSource
import com.localflow.android.model.NetworkSnapshot
import com.localflow.android.model.NetworkTransport
import com.localflow.android.model.ObservedNetwork
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Application-scoped ConnectivityManager observer. Registers one fixed callback set and merges
 * every event into an in-memory snapshot keyed by ephemeral runtime keys. Never persists network
 * handles or runtime observations and never uses deprecated NetworkInfo / getAllNetworks().
 */
@Singleton
class AndroidNetworkDataSource @Inject constructor(
    @ApplicationContext context: Context,
) : NetworkObservationSource {
    private val connectivityManager = context.getSystemService(ConnectivityManager::class.java)
    private val lock = Any()
    private val states = LinkedHashMap<String, MutableObserved>()
    private val handles = ConcurrentHashMap<String, Network>()
    private val callbacks = mutableListOf<ConnectivityManager.NetworkCallback>()
    private var defaultKey: String? = null
    private var registered = false
    private var lastError: String? = null

    private val _observation = MutableStateFlow(NetworkSnapshot())
    override val observation: StateFlow<NetworkSnapshot> = _observation.asStateFlow()

    override fun start() {
        synchronized(lock) {
            if (registered) return
            registered = true
        }
        try {
            val defaultCallback = createCallback(tracksDefault = true)
            val wifiCallback = createCallback(tracksDefault = false)
            val cellularCallback = createCallback(tracksDefault = false)
            val ethernetCallback = createCallback(tracksDefault = false)
            val vpnCapableCallback = createCallback(tracksDefault = false)

            connectivityManager.registerDefaultNetworkCallback(defaultCallback)
            connectivityManager.registerNetworkCallback(wifiRequest(), wifiCallback)
            connectivityManager.registerNetworkCallback(cellularRequest(), cellularCallback)
            connectivityManager.registerNetworkCallback(ethernetRequest(), ethernetCallback)
            connectivityManager.registerNetworkCallback(vpnCapableRequest(), vpnCapableCallback)
            synchronized(lock) {
                callbacks += listOf(defaultCallback, wifiCallback, cellularCallback, ethernetCallback, vpnCapableCallback)
                lastError = null
            }
            seedFromActiveNetwork()
        } catch (error: SecurityException) {
            synchronized(lock) {
                lastError = "LocalFlow could not register network callbacks because Android denied network access."
                publishLocked()
            }
            Log.w(TAG, "Network callback registration denied", error)
        } catch (error: Exception) {
            synchronized(lock) {
                lastError = "LocalFlow could not register all network callbacks: ${error.javaClass.simpleName}."
                publishLocked()
            }
            Log.w(TAG, "Network callback registration failed", error)
        }
    }

    override fun close() {
        val toUnregister: List<ConnectivityManager.NetworkCallback>
        synchronized(lock) {
            registered = false
            toUnregister = callbacks.toList()
            callbacks.clear()
            states.clear()
            defaultKey = null
        }
        handles.clear()
        toUnregister.forEach { callback ->
            runCatching { connectivityManager.unregisterNetworkCallback(callback) }
                .onFailure { Log.w(TAG, "Could not unregister network callback", it) }
        }
        synchronized(lock) { publishLocked() }
    }

    /** Live Network handle for a runtime key from the latest snapshot, or null if it disappeared. */
    fun networkFor(runtimeKey: String?): Network? {
        if (runtimeKey == null) return null
        val handle = handles[runtimeKey] ?: return null
        return if (isStillReachable(handle)) handle else null
    }

    private fun isStillReachable(network: Network): Boolean = try {
        connectivityManager.getNetworkCapabilities(network) != null
    } catch (_: SecurityException) {
        false
    }

    private fun seedFromActiveNetwork() {
        val active = try {
            connectivityManager.activeNetwork
        } catch (_: SecurityException) {
            null
        } ?: return
        synchronized(lock) {
            if (!registered) return
            defaultKey = keyOf(active)
            refreshLocked(active)
            publishLocked()
        }
    }

    private fun createCallback(tracksDefault: Boolean): ConnectivityManager.NetworkCallback =
        object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = handleAvailable(network, tracksDefault)
            override fun onLost(network: Network) = handleLost(network, tracksDefault)
            override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) =
                handleChanged(network, capabilities, null, tracksDefault)

            override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) =
                handleChanged(network, null, linkProperties, tracksDefault)

            override fun onUnavailable() {
                // Default network request is not used here; transport callbacks have no onUnavailable.
            }
        }

    private fun handleAvailable(network: Network, tracksDefault: Boolean) {
        synchronized(lock) {
            if (!registered) return
            if (tracksDefault) defaultKey = keyOf(network)
            refreshLocked(network)
            publishLocked()
        }
    }

    private fun handleChanged(
        network: Network,
        capabilities: NetworkCapabilities?,
        linkProperties: LinkProperties?,
        tracksDefault: Boolean,
    ) {
        synchronized(lock) {
            if (!registered) return
            if (tracksDefault) defaultKey = keyOf(network)
            refreshLocked(network, capabilities, linkProperties)
            publishLocked()
        }
    }

    private fun handleLost(network: Network, tracksDefault: Boolean) {
        synchronized(lock) {
            if (!registered) return
            val key = keyOf(network)
            states.remove(key)
            handles.remove(key)
            if (defaultKey == key) defaultKey = null
            if (defaultKey != null && !states.containsKey(defaultKey)) defaultKey = null
            if (tracksDefault && states.isEmpty()) defaultKey = null
            publishLocked()
        }
    }

    private fun refreshLocked(
        network: Network,
        providedCapabilities: NetworkCapabilities? = null,
        providedLinkProperties: LinkProperties? = null,
    ) {
        val capabilities = providedCapabilities ?: try {
            connectivityManager.getNetworkCapabilities(network)
        } catch (_: SecurityException) {
            null
        } ?: return
        val linkProperties = providedLinkProperties ?: try {
            connectivityManager.getLinkProperties(network)
        } catch (_: SecurityException) {
            null
        }
        val key = keyOf(network)
        handles[key] = network
        val transports = AndroidNetworkMapper.mapTransports(capabilities)
        val primary = AndroidNetworkMapper.primaryTransport(transports)
        val isVpn = transports.contains(NetworkTransport.VPN)
        val link = AndroidNetworkMapper.mapLinkProperties(linkProperties)
        val wifiInfo = if (transports.contains(NetworkTransport.WIFI)) {
            AndroidNetworkMapper.mapWifiInfo(capabilities.transportInfo as? WifiInfo, isWifi = true)
        } else {
            null
        }
        val observed = ObservedNetwork(
            runtimeKey = key,
            transport = primary,
            transports = transports,
            label = if (isVpn) "VPN network" else primary.label,
            isDefault = key == defaultKey,
            isVpn = isVpn,
            capabilities = AndroidNetworkMapper.mapCapabilities(capabilities),
            interfaceName = link.interfaceName,
            ipv4Addresses = link.ipv4,
            ipv6Addresses = link.ipv6,
            routes = link.routes,
            dnsServers = link.dns,
            domains = link.domains,
            mtu = link.mtu,
            privateDnsActive = link.privateDnsActive,
            privateDnsServerName = link.privateDnsServerName,
            httpProxy = link.httpProxy,
            dhcpServerAddress = link.dhcpServerAddress,
            wifi = wifiInfo,
            observedAtEpochMs = System.currentTimeMillis(),
        )
        states[key] = MutableObserved(observed)
    }

    private fun publishLocked() {
        val now = System.currentTimeMillis()
        val networks = states.values.map { state ->
            state.value.copy(isDefault = state.value.runtimeKey == defaultKey)
        }.sortedWith(
            compareByDescending<ObservedNetwork> { it.isDefault }
                .thenBy { it.transport.rank }
                .thenBy { it.interfaceName ?: "" }
                .thenBy { it.runtimeKey },
        )
        _observation.value = NetworkSnapshot(
            observedAtEpochMs = now,
            networks = networks,
            defaultNetworkKey = defaultKey,
            error = lastError,
            isObserved = true,
        )
    }

    private fun keyOf(network: Network): String = "net-${network.getNetworkHandle()}"

    private fun wifiRequest(): NetworkRequest =
        NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build()

    private fun cellularRequest(): NetworkRequest =
        NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_CELLULAR).build()

    private fun ethernetRequest(): NetworkRequest =
        NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_ETHERNET).build()

    /**
     * Request with NOT_VPN removed so VPN networks are delivered alongside non-VPN networks.
     * Transport callbacks above also match each physical network; results merge by runtime key.
     */
    private fun vpnCapableRequest(): NetworkRequest =
        NetworkRequest.Builder()
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
            .build()

    private data class MutableObserved(val value: ObservedNetwork)

    private companion object {
        const val TAG = "LocalFlowNetwork"
    }
}
