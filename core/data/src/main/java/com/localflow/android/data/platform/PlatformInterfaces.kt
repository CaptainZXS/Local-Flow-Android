package com.localflow.android.data.platform

import android.graphics.Bitmap
import android.net.Uri
import com.localflow.android.common.EngineResult
import com.localflow.android.model.CatalogSnapshot
import com.localflow.android.model.CatalogSummary
import com.localflow.android.model.DiagnosticReport
import com.localflow.android.model.DiagnosticRequest
import com.localflow.android.model.InstalledApp
import com.localflow.android.model.NetworkSnapshot
import com.localflow.android.model.ServerConnectivityReport
import com.localflow.android.model.ServerConnectivityRequest
import com.localflow.android.model.ServerTestProgress
import com.localflow.android.model.VpnPolicyPlan
import com.localflow.android.model.VpnProfileSummary
import com.localflow.android.model.VpnRuntimeSnapshot
import kotlinx.coroutines.flow.StateFlow

/**
 * Platform boundary interfaces live in :core:data so :network:android can implement them and
 * :core:domain can depend on them without a circular module dependency.
 */
interface NetworkObservationSource {
    val observation: StateFlow<NetworkSnapshot>
    fun start()
    fun close()
}

interface AppCatalog {
    val snapshot: StateFlow<CatalogSnapshot>
    fun start()
    fun close()

    suspend fun refresh(): EngineResult<CatalogSummary>
    suspend fun lookupInstalled(packageName: String): InstalledApp?
    suspend fun loadIcon(packageName: String): Bitmap?

    /** Visibility mode is reported for diagnostics/support copy. */
    val visibilityMode: String
}

interface ProbeRunner {
    suspend fun run(request: DiagnosticRequest): DiagnosticReport

    /**
     * Multi-path server connectivity verification used by onboarding and the Dashboard.
     * Unlike the single-path IPv4-literal diagnostic above, this explicitly resolves hostnames and
     * reports default-network and network-bound (e.g. Wi-Fi) results separately.
     */
    suspend fun testServer(
        request: ServerConnectivityRequest,
        onProgress: (ServerTestProgress) -> Unit = {},
    ): ServerConnectivityReport
}

interface ConfigBundleStore {
    suspend fun writeText(uri: Uri, text: String): EngineResult<Unit>
    suspend fun readText(uri: Uri, maxBytes: Int): EngineResult<String>
}

interface BackgroundWorkScheduler {
    fun schedule(minutes: Int)
}

/** Posts failure alerts when notification permission allows; true means the fingerprint was handled. */
interface AlertNotifier {
    suspend fun notifyFailure(fingerprint: String, title: String, body: String): Boolean
}

/**
 * Control boundary for LocalFlow's own VPN engine. Implemented in :network:vpn and used by the
 * domain engine/UI without a compile-time dependency on the tunnel library. Never exposes
 * profile secrets; only non-secret summaries and runtime state cross this boundary.
 */
interface VpnControl {
    val runtime: StateFlow<VpnRuntimeSnapshot>

    /** Loads the encrypted profile summary into runtime state (no-op if already loaded). */
    suspend fun bootstrap()

    /** Validates and saves a WireGuard profile (encrypted); fails while the tunnel is active. */
    suspend fun saveProfile(configText: String): EngineResult<VpnProfileSummary>

    /** Deletes the stored profile; fails while the tunnel is active. */
    suspend fun clearProfile(): EngineResult<Unit>

    /**
     * Establishes the VPN interface using the stored profile and the supplied compiled plan.
     * The caller must have already obtained VPN consent through VpnService.prepare().
     */
    suspend fun connect(plan: VpnPolicyPlan): EngineResult<VpnRuntimeSnapshot>

    /** Applies a newly compiled plan to an active tunnel (re-establish); no-op when disconnected. */
    suspend fun applyPlan(plan: VpnPolicyPlan): EngineResult<VpnRuntimeSnapshot>

    /** Safely tears down LocalFlow's tunnel and clears runtime state. */
    suspend fun disconnect(reason: String = "Disconnected by user"): EngineResult<VpnRuntimeSnapshot>
}
