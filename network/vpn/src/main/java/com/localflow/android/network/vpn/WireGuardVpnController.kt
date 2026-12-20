package com.localflow.android.network.vpn

import android.content.Context
import android.net.VpnService
import com.localflow.android.common.EngineResult
import com.localflow.android.common.LocalFlowError
import com.localflow.android.data.di.IoDispatcher
import com.localflow.android.data.platform.AppCatalog
import com.localflow.android.data.platform.VpnControl
import com.localflow.android.data.repository.AppRuleRepository
import com.localflow.android.data.repository.SettingsRepository
import com.localflow.android.model.AppRule
import com.localflow.android.model.OperatingMode
import com.localflow.android.model.TunnelScope
import com.localflow.android.model.VpnAppScopeKind
import com.localflow.android.model.VpnPolicyCompiler
import com.localflow.android.model.VpnPolicyPlan
import com.localflow.android.model.VpnProfileSummary
import com.localflow.android.model.VpnRuntimeSnapshot
import com.localflow.android.model.VpnSessionState
import com.wireguard.android.backend.Backend
import com.wireguard.android.backend.BackendException
import com.wireguard.android.backend.GoBackend
import com.wireguard.android.backend.Statistics
import com.wireguard.android.backend.Tunnel
import com.wireguard.config.Config
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject
import javax.inject.Singleton

/**
 * LocalFlow's genuine VPN engine, backed by the official WireGuard tunnel library.
 *
 * This class owns LocalFlow's own VPN service consent boundary and never changes another VPN's
 * state. Consent is obtained by the UI through VpnService.prepare() before [connect] is called;
 * the WireGuard backend checks the same consent again and refuses without it. Every interface
 * plan is compiled from saved LocalFlow policies with [VpnPolicyCompiler], validated, and applied
 * to Android's VpnService.Builder through the library's single [Tunnel].
 *
 * Honest limits:
 *  - no per-app transport pinning (Wi-Fi-only/mobile-only) and no per-destination excludeRoute;
 *  - if an apply fails, the tunnel is torn down fail-safe rather than leaving a stale plan active;
 *  - the runtime snapshot is live-only and is never persisted or exported.
 */
@Singleton
class WireGuardVpnController @Inject constructor(
    @ApplicationContext private val context: Context,
    private val profileStorage: VpnProfileStorage,
    private val settingsRepository: SettingsRepository,
    private val appRuleRepository: AppRuleRepository,
    private val appCatalog: AppCatalog,
    @IoDispatcher private val io: CoroutineDispatcher,
) : VpnControl {
    private val scope = CoroutineScope(SupervisorJob() + io)
    private val backend: GoBackend by lazy { GoBackend(context.applicationContext) }
    private val tunnel: Tunnel = object : Tunnel {
        override fun getName(): String = TUNNEL_NAME

        override fun onStateChange(newState: Tunnel.State) {
            if (newState == Tunnel.State.DOWN && !expectedTransition) {
                scope.launch { handleUnexpectedDown() }
            }
        }
    }

    private val _runtime = MutableStateFlow(
        VpnRuntimeSnapshot(
            engineAvailable = true,
            updatedAtEpochMs = System.currentTimeMillis(),
        ),
    )
    override val runtime: StateFlow<VpnRuntimeSnapshot> = _runtime

    private val mutex = Mutex()
    private var bootstrapped = false
    private var statsJob: Job? = null

    /** True while this class is intentionally calling into the backend, so callbacks are expected. */
    @Volatile
    private var expectedTransition = false

    override suspend fun bootstrap() = mutex.withLock {
        if (bootstrapped) return@withLock
        bootstrapped = true
        val loaded = try {
            val stored = profileStorage.read()
            if (stored == null) {
                LoadedProfile(null, null, "Tunnel profile not configured")
            } else {
                when (val parsed = WireGuardConfigTool.parse(stored)) {
                    is WireGuardConfigTool.ParseResult.Valid ->
                        LoadedProfile(parsed.summary, null, "WireGuard profile loaded (encrypted at rest)")
                    is WireGuardConfigTool.ParseResult.Invalid ->
                        LoadedProfile(null, "Stored tunnel profile is invalid: ${parsed.message}", "Profile load failed")
                }
            }
        } catch (e: Exception) {
            LoadedProfile(
                null,
                e.message ?: "The stored tunnel profile could not be loaded.",
                "Profile load failed",
            )
        }
        _runtime.update {
            it.copy(
                engineAvailable = true,
                profile = loaded.summary,
                session = VpnSessionState.DISCONNECTED,
                lastError = loaded.error,
                lastEvent = loaded.event,
                updatedAtEpochMs = System.currentTimeMillis(),
            )
        }
    }

    override suspend fun saveProfile(configText: String): EngineResult<VpnProfileSummary> = mutex.withLock {
        if (_runtime.value.session.isActive) {
            return EngineResult.Failure(
                LocalFlowError.Conflict("Disconnect LocalFlow VPN before replacing its tunnel profile."),
            )
        }
        when (val parsed = WireGuardConfigTool.parse(configText)) {
            is WireGuardConfigTool.ParseResult.Invalid -> EngineResult.Failure(
                LocalFlowError.Validation(parsed.message, field = "profile"),
            )
            is WireGuardConfigTool.ParseResult.Valid -> {
                try {
                    profileStorage.write(configText.trim())
                } catch (e: Exception) {
                    return EngineResult.Failure(
                        LocalFlowError.Storage(e.message ?: "The encrypted tunnel profile could not be saved."),
                    )
                }
                _runtime.update {
                    it.copy(
                        engineAvailable = true,
                        profile = parsed.summary,
                        session = VpnSessionState.DISCONNECTED,
                        activePlanFingerprint = null,
                        activePlanScope = null,
                        activePlanExplicitPackages = emptyList(),
                        activePlanExplicitPackagesTruncated = false,
                        activePlanSummary = null,
                        lastHandshakeEpochMs = null,
                        receivedBytes = 0,
                        transmittedBytes = 0,
                        lastError = null,
                        lastEvent = "WireGuard profile saved (encrypted at rest)",
                        lockdownEnabled = null,
                        alwaysOn = null,
                        lockdownStateObservable = false,
                        updatedAtEpochMs = System.currentTimeMillis(),
                    )
                }
                EngineResult.Success(parsed.summary)
            }
        }
    }

    override suspend fun clearProfile(): EngineResult<Unit> = mutex.withLock {
        if (_runtime.value.session.isActive) {
            return EngineResult.Failure(
                LocalFlowError.Conflict("Disconnect LocalFlow VPN before removing its tunnel profile."),
            )
        }
        try {
            profileStorage.clear()
        } catch (e: Exception) {
            return EngineResult.Failure(LocalFlowError.Storage(e.message ?: "The stored tunnel profile could not be removed."))
        }
        _runtime.update {
            it.copy(
                profile = null,
                session = VpnSessionState.DISCONNECTED,
                activePlanFingerprint = null,
                activePlanScope = null,
                activePlanExplicitPackages = emptyList(),
                activePlanExplicitPackagesTruncated = false,
                activePlanSummary = null,
                lastHandshakeEpochMs = null,
                receivedBytes = 0,
                transmittedBytes = 0,
                lastError = null,
                lastEvent = "WireGuard profile removed",
                lockdownEnabled = null,
                alwaysOn = null,
                lockdownStateObservable = false,
                updatedAtEpochMs = System.currentTimeMillis(),
            )
        }
        EngineResult.Success(Unit)
    }

    override suspend fun connect(plan: VpnPolicyPlan): EngineResult<VpnRuntimeSnapshot> = mutex.withLock {
        if (!plan.canEstablish || plan.explicitPackages.isEmpty()) {
            val message = plan.fatalReason ?: "The compiled VPN plan has no usable application list."
            _runtime.update {
                it.copy(
                    session = VpnSessionState.BLOCKED_OR_FAILED,
                    activePlanFingerprint = null,
                    activePlanScope = null,
                    activePlanExplicitPackages = emptyList(),
                    activePlanExplicitPackagesTruncated = false,
                    activePlanSummary = null,
                    lastHandshakeEpochMs = null,
                    receivedBytes = 0,
                    transmittedBytes = 0,
                    lastError = message,
                    lastEvent = "Connect refused: policy plan cannot be established",
                    updatedAtEpochMs = System.currentTimeMillis(),
                )
            }
            return EngineResult.Failure(LocalFlowError.Validation(message))
        }
        val current = _runtime.value
        if (current.session == VpnSessionState.ESTABLISHED && current.activePlanFingerprint == plan.fingerprint) {
            return EngineResult.Success(current)
        }
        val loaded = readValidatedProfileLocked()
        if (loaded is LoadedProfileResult.Failure) {
            return loaded.result
        }
        val valid = (loaded as LoadedProfileResult.Success).validated
        val managed = try {
            WireGuardConfigTool.buildManagedConfig(valid.config, plan)
        } catch (e: Exception) {
            return EngineResult.Failure(LocalFlowError.Validation("The WireGuard profile could not be combined with the policy plan."))
        }
        establishLocked(valid, managed, plan, rebuilding = current.session.isActive)
    }

    override suspend fun applyPlan(plan: VpnPolicyPlan): EngineResult<VpnRuntimeSnapshot> = mutex.withLock {
        val current = _runtime.value
        if (!current.session.isActive) {
            if (current.session == VpnSessionState.BLOCKED_OR_FAILED && plan.canEstablish && plan.explicitPackages.isNotEmpty()) {
                _runtime.update {
                    it.copy(
                        session = VpnSessionState.DISCONNECTED,
                        lastError = null,
                        lastEvent = "Policy updated; connect LocalFlow VPN to apply",
                        updatedAtEpochMs = System.currentTimeMillis(),
                    )
                }
            }
            return EngineResult.Success(_runtime.value)
        }
        if (current.session == VpnSessionState.ESTABLISHED &&
            current.activePlanFingerprint == plan.fingerprint &&
            plan.canEstablish
        ) {
            return EngineResult.Success(current)
        }
        if (!plan.canEstablish || plan.explicitPackages.isEmpty()) {
            val message = plan.fatalReason ?: "The updated policy has no usable application list."
            stopTunnelIgnoreFailureLocked()
            statsJob?.cancel()
            statsJob = null
            _runtime.update {
                it.copy(
                    session = VpnSessionState.BLOCKED_OR_FAILED,
                    activePlanFingerprint = null,
                    activePlanScope = null,
                    activePlanExplicitPackages = emptyList(),
                    activePlanExplicitPackagesTruncated = false,
                    activePlanSummary = null,
                    lastHandshakeEpochMs = null,
                    receivedBytes = 0,
                    transmittedBytes = 0,
                    lastError = message,
                    lastEvent = "LocalFlow VPN stopped: updated policy cannot be established",
                    lockdownEnabled = null,
                    alwaysOn = null,
                    lockdownStateObservable = false,
                    updatedAtEpochMs = System.currentTimeMillis(),
                )
            }
            return EngineResult.Failure(LocalFlowError.Validation(message))
        }
        val loaded = readValidatedProfileLocked(tearDownOnFailure = true)
        if (loaded is LoadedProfileResult.Failure) {
            return loaded.result
        }
        val valid = (loaded as LoadedProfileResult.Success).validated
        val managed = try {
            WireGuardConfigTool.buildManagedConfig(valid.config, plan)
        } catch (e: Exception) {
            stopTunnelIgnoreFailureLocked()
            statsJob?.cancel()
            statsJob = null
            blockAfterFailureLocked("The WireGuard profile could not be combined with the updated policy plan.")
            return EngineResult.Failure(LocalFlowError.Validation("The WireGuard profile could not be combined with the updated policy plan."))
        }
        establishLocked(valid, managed, plan, rebuilding = true)
    }

    override suspend fun disconnect(reason: String): EngineResult<VpnRuntimeSnapshot> = mutex.withLock {
        statsJob?.cancel()
        statsJob = null
        val current = _runtime.value
        val backendMayBeRunning = current.session.isActive || current.activePlanFingerprint != null
        if (backendMayBeRunning) {
            val stopped = try {
                expectedTransition = true
                backend.setState(tunnel, Tunnel.State.DOWN, null)
                true
            } catch (t: Throwable) {
                false
            } finally {
                expectedTransition = false
            }
            if (!stopped) {
                val stillUp = try {
                    backend.getState(tunnel) == Tunnel.State.UP
                } catch (_: Throwable) {
                    false
                }
                if (stillUp) {
                    val message = "Could not stop LocalFlow's VPN interface. It may still be active; try disconnecting again."
                    _runtime.update {
                        it.copy(lastError = message, lastEvent = "Disconnect failed", updatedAtEpochMs = System.currentTimeMillis())
                    }
                    return EngineResult.Failure(LocalFlowError.Network(message))
                }
            }
        }
        _runtime.update {
            it.copy(
                session = VpnSessionState.DISCONNECTED,
                activePlanFingerprint = null,
                activePlanScope = null,
                activePlanExplicitPackages = emptyList(),
                activePlanExplicitPackagesTruncated = false,
                activePlanSummary = null,
                lastHandshakeEpochMs = null,
                receivedBytes = 0,
                transmittedBytes = 0,
                lastError = null,
                lastEvent = reason,
                lockdownEnabled = null,
                alwaysOn = null,
                lockdownStateObservable = false,
                updatedAtEpochMs = System.currentTimeMillis(),
            )
        }
        EngineResult.Success(_runtime.value)
    }

    /** Compiles the current saved policies for display/validation without establishing a VPN. */
    suspend fun compileCurrentPlan(): VpnPolicyPlan {
        val settings = settingsRepository.current()
        return compilePlan(settings.tunnelScope)
    }

    private suspend fun compilePlan(scope: TunnelScope): VpnPolicyPlan {
        val rules: List<AppRule> = appRuleRepository.getAll()
        val installed = appCatalog.snapshot.value.entries.map { it.packageName }.toSet()
        // Even when Monitor Mode is selected the plan is useful for preview/status, never applied.
        return VpnPolicyCompiler.compile(
            VpnPolicyCompiler.Input(
                scope = scope,
                ownPackageName = context.packageName,
                appRules = rules,
                installedPackages = installed,
            ),
        )
    }

    private sealed interface LoadedProfileResult {
        data class Success(val validated: WireGuardConfigTool.ParseResult.Valid) : LoadedProfileResult
        data class Failure(val result: EngineResult<VpnRuntimeSnapshot>) : LoadedProfileResult
    }

    private data class LoadedProfile(
        val summary: VpnProfileSummary?,
        val error: String?,
        val event: String,
    )

    private suspend fun readValidatedProfileLocked(
        tearDownOnFailure: Boolean = false,
    ): LoadedProfileResult {
        val stored = try {
            profileStorage.read()
        } catch (e: Exception) {
            val message = e.message ?: "The stored tunnel profile could not be read."
            if (tearDownOnFailure) {
                stopTunnelIgnoreFailureLocked()
                statsJob?.cancel()
                statsJob = null
                blockAfterFailureLocked(message)
            } else {
                _runtime.update {
                    it.copy(
                        session = VpnSessionState.BLOCKED_OR_FAILED,
                        activePlanFingerprint = null,
                        activePlanScope = null,
                        activePlanExplicitPackages = emptyList(),
                        activePlanSummary = null,
                        lastError = message,
                        lastEvent = "Could not load the stored tunnel profile",
                        updatedAtEpochMs = System.currentTimeMillis(),
                    )
                }
            }
            return LoadedProfileResult.Failure(EngineResult.Failure(LocalFlowError.Storage(message)))
        }
        if (stored == null) {
            val message = "No WireGuard tunnel profile is configured. Import a WireGuard profile before connecting."
            if (tearDownOnFailure) {
                stopTunnelIgnoreFailureLocked()
                statsJob?.cancel()
                statsJob = null
                blockAfterFailureLocked(message)
            } else {
                _runtime.update {
                    it.copy(
                        profile = null,
                        session = VpnSessionState.DISCONNECTED,
                        lastError = message,
                        lastEvent = "Connect refused: no tunnel profile configured",
                        updatedAtEpochMs = System.currentTimeMillis(),
                    )
                }
            }
            return LoadedProfileResult.Failure(EngineResult.Failure(LocalFlowError.Validation(message, field = "profile")))
        }
        return when (val parsed = WireGuardConfigTool.parse(stored)) {
            is WireGuardConfigTool.ParseResult.Invalid -> {
                val message = "The stored tunnel profile is invalid: ${parsed.message}"
                if (tearDownOnFailure) {
                    stopTunnelIgnoreFailureLocked()
                    statsJob?.cancel()
                    statsJob = null
                    blockAfterFailureLocked(message)
                } else {
                    _runtime.update {
                        it.copy(
                            profile = null,
                            session = VpnSessionState.DISCONNECTED,
                            lastError = message,
                            lastEvent = "Connect refused: stored tunnel profile is invalid",
                            updatedAtEpochMs = System.currentTimeMillis(),
                        )
                    }
                }
                LoadedProfileResult.Failure(EngineResult.Failure(LocalFlowError.Validation(message, field = "profile")))
            }
            is WireGuardConfigTool.ParseResult.Valid -> LoadedProfileResult.Success(parsed)
        }
    }

    private suspend fun establishLocked(
        validated: WireGuardConfigTool.ParseResult.Valid,
        managed: Config,
        plan: VpnPolicyPlan,
        rebuilding: Boolean,
    ): EngineResult<VpnRuntimeSnapshot> {
        _runtime.update {
            it.copy(
                engineAvailable = true,
                profile = validated.summary,
                session = if (rebuilding) VpnSessionState.REBUILDING else VpnSessionState.CONNECTING,
                lastError = null,
                lastEvent = if (rebuilding) "Re-establishing LocalFlow VPN interface with updated policy" else "Establishing LocalFlow VPN interface",
                updatedAtEpochMs = System.currentTimeMillis(),
            )
        }
        val backendState: Tunnel.State
        try {
            // The WireGuard backend itself calls VpnService.prepare() and throws VPN_NOT_AUTHORIZED
            // if Android VPN consent is missing, so connect cannot bypass the system dialog.
            expectedTransition = true
            backendState = backend.setState(tunnel, Tunnel.State.UP, managed)
        } catch (t: Throwable) {
            expectedTransition = false
            val message = describeBackendFailure(t)
            stopTunnelIgnoreFailureLocked()
            statsJob?.cancel()
            statsJob = null
            blockAfterFailureLocked(message)
            return EngineResult.Failure(LocalFlowError.Network(message))
        } finally {
            expectedTransition = false
        }
        if (backendState != Tunnel.State.UP) {
            val message = "The WireGuard engine did not bring the interface up. No tunnel is active."
            stopTunnelIgnoreFailureLocked()
            statsJob?.cancel()
            statsJob = null
            blockAfterFailureLocked(message)
            return EngineResult.Failure(LocalFlowError.Network(message))
        }
        val version = try {
            backend.version
        } catch (_: Throwable) {
            null
        }
        val lockdown = try {
            backend.isLockdownEnabled
        } catch (_: Throwable) {
            null
        }
        val alwaysOn = try {
            backend.isAlwaysOn
        } catch (_: Throwable) {
            null
        }
        val revision = _runtime.value.activePlanRevision + 1
        _runtime.update {
            it.copy(
                session = VpnSessionState.ESTABLISHED,
                profile = validated.summary,
                tunnelScope = plan.tunnelScope,
                activePlanRevision = revision,
                activePlanFingerprint = plan.fingerprint,
                activePlanScope = plan.scopeKind,
                activePlanExplicitPackages = plan.explicitPackages.take(MAX_DISPLAY_PACKAGES),
                activePlanExplicitPackagesTruncated = plan.explicitPackages.size > MAX_DISPLAY_PACKAGES,
                activePlanSummary = planSummary(plan),
                lastHandshakeEpochMs = null,
                receivedBytes = 0,
                transmittedBytes = 0,
                lastError = null,
                lastEvent = if (rebuilding) {
                    "LocalFlow VPN interface re-established with the current policy"
                } else {
                    "LocalFlow VPN interface established (${plan.scopeKind.label}, ${plan.explicitPackages.size} package(s))"
                },
                updatedAtEpochMs = System.currentTimeMillis(),
                wireGuardVersion = version ?: it.wireGuardVersion,
                lockdownEnabled = lockdown,
                alwaysOn = alwaysOn,
                lockdownStateObservable = lockdown != null,
            )
        }
        readStatistics()?.let { applyStatistics(it) }
        startStatsPolling()
        return EngineResult.Success(_runtime.value)
    }

    private suspend fun blockAfterFailureLocked(message: String) {
        _runtime.update {
            it.copy(
                session = VpnSessionState.BLOCKED_OR_FAILED,
                activePlanFingerprint = null,
                activePlanScope = null,
                activePlanExplicitPackages = emptyList(),
                activePlanExplicitPackagesTruncated = false,
                activePlanSummary = null,
                lastHandshakeEpochMs = null,
                receivedBytes = 0,
                transmittedBytes = 0,
                lastError = message,
                lastEvent = "LocalFlow VPN could not be established or updated",
                lockdownEnabled = null,
                alwaysOn = null,
                lockdownStateObservable = false,
                updatedAtEpochMs = System.currentTimeMillis(),
            )
        }
    }

    private fun stopTunnelIgnoreFailureLocked() {
        try {
            expectedTransition = true
            backend.setState(tunnel, Tunnel.State.DOWN, null)
        } catch (_: Throwable) {
            // Best-effort fail-safe teardown; runtime state below never claims the tunnel is up.
        } finally {
            expectedTransition = false
        }
    }

    private suspend fun handleUnexpectedDown() {
        mutex.withLock {
            if (!_runtime.value.session.isActive && _runtime.value.activePlanFingerprint == null) return@withLock
            statsJob?.cancel()
            statsJob = null
            _runtime.update {
                it.copy(
                    session = VpnSessionState.DISCONNECTED,
                    activePlanFingerprint = null,
                    activePlanScope = null,
                    activePlanExplicitPackages = emptyList(),
                    activePlanExplicitPackagesTruncated = false,
                    activePlanSummary = null,
                    lastHandshakeEpochMs = null,
                    receivedBytes = 0,
                    transmittedBytes = 0,
                    lastError = "LocalFlow's VPN service was stopped by Android (for example because VPN permission was revoked or another VPN replaced it).",
                    lastEvent = "LocalFlow VPN disconnected externally",
                    lockdownEnabled = null,
                    alwaysOn = null,
                    lockdownStateObservable = false,
                    updatedAtEpochMs = System.currentTimeMillis(),
                )
            }
        }
    }

    private fun startStatsPolling() {
        statsJob?.cancel()
        statsJob = scope.launch {
            while (isActive) {
                delay(STATS_POLL_MS)
                if (!_runtime.value.session.isActive) break
                val statistics = readStatistics() ?: continue
                applyStatistics(statistics)
            }
        }
    }

    private fun readStatistics(): Statistics? = try {
        backend.getStatistics(tunnel)
    } catch (_: Throwable) {
        null
    }

    private fun applyStatistics(statistics: Statistics) {
        val peers = statistics.peers().mapNotNull { statistics.peer(it) }
        val latestHandshake = peers
            .map { it.latestHandshakeEpochMillis() }
            .filter { it > 0L }
            .maxOrNull()
        _runtime.update { current ->
            if (!current.session.isActive) return@update current
            current.copy(
                lastHandshakeEpochMs = latestHandshake,
                receivedBytes = statistics.totalRx(),
                transmittedBytes = statistics.totalTx(),
                updatedAtEpochMs = System.currentTimeMillis(),
            )
        }
    }

    private fun planSummary(plan: VpnPolicyPlan): String =
        "${plan.scopeKind.label} · ${plan.explicitPackages.size} package(s) · ${plan.tunnelScope.displayName}"

    private fun describeBackendFailure(t: Throwable): String = when (t) {
        is BackendException -> when (t.reason) {
            BackendException.Reason.VPN_NOT_AUTHORIZED ->
                "Android VPN permission is not granted or was revoked. Connect LocalFlow VPN again and approve the system consent dialog."
            BackendException.Reason.UNABLE_TO_START_VPN ->
                "Android did not start LocalFlow's VPN service in time. No tunnel was established."
            BackendException.Reason.TUN_CREATION_ERROR ->
                "Android could not create the VPN network interface. Check that no other VPN blocks LocalFlow and try again."
            BackendException.Reason.TUNNEL_MISSING_CONFIG ->
                "No tunnel configuration was supplied to the WireGuard engine."
            BackendException.Reason.GO_ACTIVATION_ERROR_CODE ->
                "The WireGuard engine could not activate the tunnel for this profile."
            BackendException.Reason.DNS_RESOLUTION_FAILURE ->
                "The WireGuard endpoint host could not be resolved while activating the tunnel."
            BackendException.Reason.WG_QUICK_CONFIG_ERROR_CODE ->
                "The WireGuard engine rejected the compiled interface configuration."
            BackendException.Reason.UNKNOWN_KERNEL_MODULE_NAME ->
                "The WireGuard engine reported an unsupported configuration."
            else -> "The WireGuard engine reported an unknown failure (${t.reason.name})."
        }
        is UnsatisfiedLinkError, is NoClassDefFoundError ->
            "The WireGuard native engine could not be loaded on this device (${t.javaClass.simpleName})."
        is SecurityException ->
            "Android denied LocalFlow's VPN service start (${t.javaClass.simpleName})."
        is VpnProfileStoreException -> t.message ?: "The stored tunnel profile is unavailable."
        else -> "The WireGuard engine could not establish LocalFlow VPN (${t.javaClass.simpleName})."
    }

    companion object {
        const val TUNNEL_NAME = "localflow"
        const val MAX_DISPLAY_PACKAGES = 64
        private const val STATS_POLL_MS = 2_000L
    }
}
