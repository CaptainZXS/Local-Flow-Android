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
