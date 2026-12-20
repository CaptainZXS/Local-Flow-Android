package com.localflow.android.domain

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
import com.localflow.android.common.EngineResult
import com.localflow.android.common.IpV4
import com.localflow.android.common.Limits
import com.localflow.android.common.LocalFlowError
import com.localflow.android.data.bundle.BundleCodec
import com.localflow.android.data.di.DefaultDispatcher
import com.localflow.android.data.log.LogRepository
import com.localflow.android.data.platform.AlertNotifier
import com.localflow.android.data.platform.AppCatalog
import com.localflow.android.data.platform.BackgroundWorkScheduler
import com.localflow.android.data.platform.ConfigBundleStore
import com.localflow.android.data.platform.NetworkObservationSource
import com.localflow.android.data.platform.ProbeRunner
import com.localflow.android.data.platform.VpnControl
import dagger.hilt.android.qualifiers.ApplicationContext
import com.localflow.android.data.repository.AppRuleRepository
import com.localflow.android.data.repository.ConfigRepository
import com.localflow.android.data.repository.DiagnosticHistoryRepository
import com.localflow.android.data.repository.IpRuleRepository
import com.localflow.android.data.repository.OnboardingRepository
import com.localflow.android.data.repository.SettingsRepository
import com.localflow.android.model.ActivityItem
import com.localflow.android.model.AlertDecider
import com.localflow.android.model.AppRule
import com.localflow.android.model.AppRuleView
import com.localflow.android.model.AppSummary
import com.localflow.android.model.BaselineInspector
import com.localflow.android.model.CatalogSummary
import com.localflow.android.model.DiagnosticReport
import com.localflow.android.model.DiagnosticRequest
import com.localflow.android.model.EngineView
import com.localflow.android.model.ExportSummary
import com.localflow.android.model.FailureFingerprint
import com.localflow.android.model.ImportSummary
import com.localflow.android.model.IpRule
import com.localflow.android.model.IpRuleDraft
import com.localflow.android.model.IpRuleView
import com.localflow.android.model.IpSummary
import com.localflow.android.model.LogEntry
import com.localflow.android.model.LogSeverity
import com.localflow.android.model.NetworkPolicy
import com.localflow.android.model.OperatingMode
import com.localflow.android.model.OnboardingState
import com.localflow.android.model.RuleStatus
import com.localflow.android.model.ServerConnectivityReport
import com.localflow.android.model.ServerConnectivityRequest
import com.localflow.android.model.ServerTarget
import com.localflow.android.model.ServerTargetDraft
import com.localflow.android.model.ServerTestProgress
import com.localflow.android.model.Settings
import com.localflow.android.model.StatusClassifier
import com.localflow.android.model.TunnelScope
import com.localflow.android.model.UiMessage
import com.localflow.android.model.UiMessageKind
import com.localflow.android.model.VpnObservationClassifier
import com.localflow.android.model.VpnPolicy
import com.localflow.android.model.VpnPolicyCompiler
import com.localflow.android.model.VpnProfileSummary
import com.localflow.android.model.VpnRuntimeSnapshot
import com.localflow.android.model.VpnSessionState
import com.localflow.android.model.VpnUserChoice
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class DefaultLocalFlowEngine @Inject constructor(
    private val ipRuleRepository: IpRuleRepository,
    private val appRuleRepository: AppRuleRepository,
    private val settingsRepository: SettingsRepository,
    private val onboardingRepository: OnboardingRepository,
    private val diagnosticHistoryRepository: DiagnosticHistoryRepository,
    private val logRepository: LogRepository,
    private val configRepository: ConfigRepository,
    private val networkSource: NetworkObservationSource,
    private val appCatalog: AppCatalog,
    private val probeRunner: ProbeRunner,
    private val bundleStore: ConfigBundleStore,
    private val backgroundScheduler: BackgroundWorkScheduler,
    private val alertNotifier: AlertNotifier,
    private val vpnControl: VpnControl,
    @ApplicationContext private val context: Context,
    @DefaultDispatcher private val dispatcher: CoroutineDispatcher,
) : LocalFlowEngine {

    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val reconcileMutex = Mutex()
    private val reconcileRequests = MutableSharedFlow<String>(extraBufferCapacity = 64)
    private val messageIds = AtomicLong(0)

    private val _view = MutableStateFlow(EngineView())
    override val view: StateFlow<EngineView> = _view.asStateFlow()

    private val _messages = MutableSharedFlow<UiMessage>(extraBufferCapacity = 16)
    override val messages: SharedFlow<UiMessage> = _messages.asSharedFlow()

    private val previousIpStatuses = HashMap<String, RuleStatus>()
    private val previousAppStatuses = HashMap<String, RuleStatus>()
    private var previousNetworkSignature: String? = null
    private var previousVpnSignature: String? = null
    private var previousNetworkError: String? = null
    private var lastDeferredAlertFingerprint: String? = null

    private val lookupCache = HashMap<String, com.localflow.android.model.InstalledApp?>()
    private var lookupCacheStamp: Long? = null

    private var started = false
    private var reconcileCount = 0L
    private var pollJob: Job? = null
    private var lastImportSummary: ImportSummary? = null
    private var applying = false
    private var lastNetworkChangeEpochMs: Long? = null
    private var previousVpnPlanFingerprint: String? = null
    private var previousOperatingModeForVpn: OperatingMode? = null
    private var previousVpnSession: VpnSessionState? = null

    override suspend fun start() {
        if (started) return
        started = true
        networkSource.start()
        appCatalog.start()
        try {
            vpnControl.bootstrap()
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Log.w(TAG, "Could not load the encrypted VPN profile at startup", error)
        }
        try {
            backgroundScheduler.schedule(settingsRepository.current().backgroundCheckMinutes)
        } catch (error: Exception) {
            Log.w(TAG, "Could not schedule background work at startup", error)
        }
        scope.launch {
            reconcileRequests.collect { reason ->
                try {
                    reconcileNow(reason)
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    Log.e(TAG, "Reconcile failed for reason: $reason", error)
                }
            }
        }
        scope.launch {
            settingsRepository.settings.collect { requestReconcile("Settings changed") }
        }
        scope.launch {
            ipRuleRepository.rules.collect { requestReconcile("IP rules changed") }
        }
        scope.launch {
            appRuleRepository.rules.collect { requestReconcile("App policies changed") }
        }
        scope.launch {
            networkSource.observation.collect { requestReconcile("Network state changed") }
        }
        scope.launch {
            appCatalog.snapshot.collect { requestReconcile("Application catalog changed") }
        }
        scope.launch {
            vpnControl.runtime.collect { requestReconcile("VPN runtime changed") }
        }
        scope.launch {
            diagnosticHistoryRepository.history.collect { requestReconcile("Diagnostic history changed") }
        }
        scope.launch {
            onboardingRepository.state.collect { onboarding ->
                _view.update { current -> current.copy(onboarding = onboarding) }
            }
        }
        scope.launch {
            logRepository.entries.collect { entries ->
                _view.update { current ->
                    current.copy(logs = entries, activity = buildActivity(entries))
                }
            }
        }
        pollJob = scope.launch {
            while (isActive) {
                val seconds = try {
                    settingsRepository.current().foregroundPollSeconds
                } catch (_: Exception) {
                    Limits.DEFAULT_FOREGROUND_POLL_SECONDS
                }
                delay(seconds * 1000L)
                requestReconcile("Foreground poll")
            }
        }
        reconcileNow("Startup")
    }

    override fun close() {
        started = false
        pollJob?.cancel()
        scope.cancel()
        runCatching { networkSource.close() }
        runCatching { appCatalog.close() }
    }

    override suspend fun refresh() {
        reconcileNow("Manual refresh")
    }

    override suspend fun refreshApps(): EngineResult<CatalogSummary> {
        val result = appCatalog.refresh()
        when (result) {
            is EngineResult.Success -> engineLog(LogSeverity.INFO, "Catalog", "Application catalog refreshed: ${result.value.visibleCount} visible app(s).")
            is EngineResult.Failure -> engineLog(LogSeverity.WARN, "Catalog", "Application catalog refresh failed: ${result.error.userMessage}")
        }
        reconcileNow("Application catalog refresh")
        return result
    }

    override suspend fun loadAppIcon(packageName: String): Bitmap? = try {
        appCatalog.loadIcon(packageName)
    } catch (_: Exception) {
        null
    }

    // ---- IP rules ----

    override suspend fun addIpRule(draft: IpRuleDraft): EngineResult<IpRule> {
        val result = ipRuleRepository.add(draft)
        if (result is EngineResult.Success) {
            engineLog(LogSeverity.INFO, "IP rules", "IP rule added: ${result.value.name}")
            reconcileNow("IP rule added")
        }
        return result
    }

    override suspend fun updateIpRule(id: String, draft: IpRuleDraft): EngineResult<IpRule> {
        val result = ipRuleRepository.update(id, draft)
        when (result) {
            is EngineResult.Success -> {
                engineLog(LogSeverity.INFO, "IP rules", "IP rule updated: ${result.value.name}")
                reconcileNow("IP rule updated")
            }
            is EngineResult.Failure -> engineLog(LogSeverity.WARN, "IP rules", "IP rule update rejected: ${result.error.userMessage}")
        }
        return result
    }

    override suspend fun deleteIpRule(id: String): EngineResult<Unit> {
        val result = ipRuleRepository.delete(id)
        if (result is EngineResult.Success) {
            engineLog(LogSeverity.INFO, "IP rules", "IP rule removed.")
            reconcileNow("IP rule removed")
        }
        return result
    }

    override suspend fun setIpRuleEnabled(id: String, enabled: Boolean): EngineResult<Unit> {
        val result = ipRuleRepository.setEnabled(id, enabled)
        if (result is EngineResult.Success) {
            engineLog(LogSeverity.INFO, "IP rules", if (enabled) "IP rule enabled." else "IP rule disabled.")
            reconcileNow("IP rule toggled")
        }
        return result
    }

    // ---- App policies ----

    override suspend fun addAppRule(
        packageName: String,
        displayName: String?,
        networkPolicy: NetworkPolicy,
        vpnPolicy: VpnPolicy,
        description: String,
    ): EngineResult<AppRule> {
        val installed = appCatalog.snapshot.value.entries.firstOrNull { it.packageName == packageName }
            ?: appCatalog.lookupInstalled(packageName)
            ?: return EngineResult.Failure(
                LocalFlowError.NotFound("The selected application is not installed or is not visible under Android package visibility rules."),
            )
        val result = appRuleRepository.add(packageName, displayName, networkPolicy, vpnPolicy, description, installed)
        if (result is EngineResult.Success) {
            engineLog(
                LogSeverity.INFO,
                "App policies",
                "App policy added: ${result.value.name} (${networkPolicy.name} + ${vpnPolicy.name})",
            )
            reconcileNow("App policy added")
        }
        return result
    }

    override suspend fun updateAppRule(
        id: String,
        displayName: String?,
        networkPolicy: NetworkPolicy,
        vpnPolicy: VpnPolicy,
        description: String,
    ): EngineResult<AppRule> {
        val result = appRuleRepository.update(id, displayName, networkPolicy, vpnPolicy, description)
        if (result is EngineResult.Success) {
            engineLog(
                LogSeverity.INFO,
                "App policies",
                "App policy updated: ${result.value.name} (${networkPolicy.name} + ${vpnPolicy.name})",
            )
            reconcileNow("App policy updated")
        }
        return result
    }

    override suspend fun deleteAppRule(id: String): EngineResult<Unit> {
        val result = appRuleRepository.delete(id)
        if (result is EngineResult.Success) {
            engineLog(LogSeverity.INFO, "App policies", "App policy removed.")
            reconcileNow("App policy removed")
        }
        return result
    }

    override suspend fun setAppRuleEnabled(id: String, enabled: Boolean): EngineResult<Unit> {
        val result = appRuleRepository.setEnabled(id, enabled)
        if (result is EngineResult.Success) {
            engineLog(LogSeverity.INFO, "App policies", if (enabled) "App policy enabled." else "App policy disabled.")
            reconcileNow("App policy toggled")
        }
        return result
    }

    override suspend fun approveAppBaseline(id: String): EngineResult<AppRule> {
        val rule = appRuleRepository.getById(id)
            ?: return EngineResult.Failure(LocalFlowError.NotFound("That app policy no longer exists."))
        val installed = appCatalog.snapshot.value.entries.firstOrNull { it.packageName == rule.packageName }
            ?: appCatalog.lookupInstalled(rule.packageName)
            ?: return EngineResult.Failure(
                LocalFlowError.NotFound("The managed package is not installed or is not visible under Android package visibility rules."),
            )
        val result = appRuleRepository.approveBaseline(id, installed)
        if (result is EngineResult.Success) {
            engineLog(LogSeverity.INFO, "App policies", "Approved installed baseline for ${result.value.name}.")
            reconcileNow("App baseline approved")
        }
        return result
    }

    // ---- Diagnostics ----

    override suspend fun runDiagnostic(request: DiagnosticRequest): EngineResult<DiagnosticReport> {
        val validation = IpV4.validate(request.destination)
        if (validation is IpV4.Result.Invalid) {
            return EngineResult.Failure(LocalFlowError.Validation(validation.reason, field = "destination"))
        }
        if (request.port != null && request.port !in 1..65535) {
            return EngineResult.Failure(
                LocalFlowError.Validation("Port must be between 1 and 65535, or leave blank.", field = "port"),
            )
        }
        val settings = settingsRepository.current()
        val clamped = request.copy(
            destination = (validation as IpV4.Result.Valid).canonical,
            timeoutMs = request.timeoutMs.coerceIn(Limits.MIN_DIAGNOSTIC_TIMEOUT_MS, Limits.MAX_DIAGNOSTIC_TIMEOUT_MS),
        )
        val report = try {
            probeRunner.run(clamped)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Log.e(TAG, "Probe runner failed unexpectedly", error)
            engineLog(LogSeverity.ERROR, "Diagnostics", "Diagnostic could not run: ${error.javaClass.simpleName}")
            return EngineResult.Failure(
                LocalFlowError.Unexpected("The diagnostic could not run: ${error.javaClass.simpleName}.", error.message),
            )
        }
        val saved = diagnosticHistoryRepository.add(report)
        if (saved is EngineResult.Failure) {
            Log.w(TAG, "Diagnostic history save failed: ${saved.error.userMessage}")
            engineLog(LogSeverity.WARN, "Diagnostics", "Diagnostic finished but history could not be saved: ${saved.error.userMessage}")
        } else {
            engineLog(
                LogSeverity.INFO,
                "Diagnostics",
                "Diagnostic completed: ${report.outcome.wire}" +
                    (report.failureKind?.let { " (${it.token})" } ?: "") +
                    " in ${report.tcp?.durationMs ?: 0} ms.",
            )
        }
        if (settings.logLevel == "debug") {
            engineLog(LogSeverity.DEBUG, "Diagnostics", "Diagnostic path: ${report.pathKind.name}, bind=${report.boundToSelectedNetwork}.")
        }
        reconcileNow("Diagnostic finished")
        return EngineResult.Success(report)
    }

    override suspend fun clearDiagnosticHistory(): EngineResult<Unit> {
        val result = diagnosticHistoryRepository.clear()
        if (result is EngineResult.Success) {
            engineLog(LogSeverity.INFO, "Diagnostics", "Diagnostic history cleared.")
            reconcileNow("Diagnostic history cleared")
        }
        return result
    }

    // ---- Settings ----

    override suspend fun updateSettings(transform: (Settings) -> Settings): EngineResult<Settings> {
        val previous = settingsRepository.current()
        val updated = try {
            settingsRepository.update(transform)
        } catch (error: Exception) {
            Log.w(TAG, "Could not save settings", error)
            return EngineResult.Failure(LocalFlowError.Storage("Could not save settings.", error.message))
        }
        if (updated.backgroundCheckMinutes != previous.backgroundCheckMinutes) {
            try {
                backgroundScheduler.schedule(updated.backgroundCheckMinutes)
            } catch (error: Exception) {
                Log.w(TAG, "Could not reschedule background check", error)
                engineLog(LogSeverity.WARN, "Settings", "Could not reschedule periodic background check.")
            }
        }
        engineLog(LogSeverity.INFO, "Settings", "Settings updated.")
        reconcileNow("Settings updated")
        return EngineResult.Success(updated)
    }

    override suspend fun setOperatingMode(mode: OperatingMode): EngineResult<Settings> {
        if (mode == OperatingMode.LOCALFLOW_VPN) {
            val runtime = vpnControl.runtime.value
            if (!runtime.engineAvailable) {
                return EngineResult.Failure(
                    LocalFlowError.PlatformUnsupported("No WireGuard VPN engine is available in this build."),
                )
            }
            if (runtime.profile == null) {
                return EngineResult.Failure(
                    LocalFlowError.Validation(
                        "Import and save a WireGuard profile before selecting LocalFlow VPN Mode.",
                        field = "profile",
                    ),
                )
            }
        }
        val updated = try {
            settingsRepository.update { it.copy(operatingMode = mode) }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Log.w(TAG, "Could not persist operating mode", error)
            return EngineResult.Failure(LocalFlowError.Storage("Could not save the operating mode.", error.message))
        }
        engineLog(
            LogSeverity.INFO,
            "Settings",
            if (mode == OperatingMode.LOCALFLOW_VPN) {
                "LocalFlow VPN Mode selected. No tunnel starts until you press Connect and approve Android's VPN consent dialog."
            } else {
                "Monitor Mode selected. LocalFlow does not run a VPN service in Monitor Mode."
            },
        )
        reconcileNow("Operating mode changed")
        return EngineResult.Success(updated)
    }

    override suspend fun setTunnelScope(scope: TunnelScope): EngineResult<Settings> {
        val updated = try {
            settingsRepository.update { it.copy(tunnelScope = scope) }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Log.w(TAG, "Could not persist tunnel scope", error)
            return EngineResult.Failure(LocalFlowError.Storage("Could not save the tunnel scope.", error.message))
        }
        engineLog(LogSeverity.INFO, "VPN", "Tunnel scope saved: ${scope.displayName}.")
        reconcileNow("Tunnel scope changed")
        return EngineResult.Success(updated)
    }

    override suspend fun saveVpnProfile(configText: String): EngineResult<VpnProfileSummary> {
        val result = vpnControl.saveProfile(configText)
        when (result) {
            is EngineResult.Success -> {
                engineLog(
                    LogSeverity.INFO,
                    "VPN",
                    "WireGuard profile saved encrypted at rest: ${result.value.addressFamilyLabel}, " +
                        "${result.value.dnsServerCount} DNS server(s), ${result.value.mtuLabel}.",
                )
                reconcileNow("VPN profile saved")
            }
            is EngineResult.Failure ->
                engineLog(LogSeverity.WARN, "VPN", "WireGuard profile rejected: ${result.error.userMessage}")
        }
        return result
    }

    override suspend fun clearVpnProfile(): EngineResult<Unit> {
        val result = vpnControl.clearProfile()
        if (result is EngineResult.Success) {
            engineLog(LogSeverity.INFO, "VPN", "WireGuard profile removed.")
            reconcileNow("VPN profile removed")
        } else if (result is EngineResult.Failure) {
            engineLog(LogSeverity.WARN, "VPN", "Could not remove WireGuard profile: ${result.error.userMessage}")
        }
        return result
    }

    override suspend fun connectVpn(): EngineResult<VpnRuntimeSnapshot> {
        val settings = settingsRepository.current()
        if (settings.operatingMode != OperatingMode.LOCALFLOW_VPN) {
            return EngineResult.Failure(
                LocalFlowError.Validation("Select LocalFlow VPN Mode before connecting.", field = "operatingMode"),
            )
        }
        val catalog = appCatalog.snapshot.value
        val plan = compileVpnPlan(settings, appRuleRepository.getAll(), catalog.entries.map { it.packageName }.toSet())
        val result = vpnControl.connect(plan)
        when (result) {
            is EngineResult.Success -> {
                engineLog(
                    LogSeverity.INFO,
                    "VPN",
                    "LocalFlow VPN ${result.value.sessionLabel}: ${result.value.activePlanSummary ?: "no plan"}. " +
                        "Android enforces the interface app list; LocalFlow cannot verify per-app packets.",
                )
            }
            is EngineResult.Failure ->
                engineLog(LogSeverity.WARN, "VPN", "LocalFlow VPN connect failed: ${result.error.userMessage}")
        }
        reconcileNow("VPN connect requested")
        return result
    }

    override suspend fun disconnectVpn(): EngineResult<VpnRuntimeSnapshot> {
        val result = vpnControl.disconnect("Disconnected by user")
        when (result) {
            is EngineResult.Success -> {
                engineLog(LogSeverity.INFO, "VPN", "LocalFlow VPN disconnected by user.")
            }
            is EngineResult.Failure ->
                engineLog(LogSeverity.WARN, "VPN", "LocalFlow VPN disconnect failed: ${result.error.userMessage}")
        }
        reconcileNow("VPN disconnect requested")
        return result
    }

    private fun compileVpnPlan(
        settings: Settings,
        appRules: List<AppRule>,
        installedPackages: Set<String>,
    ) = VpnPolicyCompiler.compile(
        VpnPolicyCompiler.Input(
            scope = settings.tunnelScope,
            ownPackageName = context.packageName,
            appRules = appRules,
            installedPackages = installedPackages,
        ),
    )

    // ---- Bundle export / import ----

    override suspend fun exportBundle(uri: Uri): EngineResult<ExportSummary> {
        setApplying(true)
        try {
            val settings = settingsRepository.current()
            val ipRules = ipRuleRepository.getAll()
            val appRules = appRuleRepository.getAll()
            val json = BundleCodec.encode(settings, ipRules, appRules)
            val result = bundleStore.writeText(uri, json)
            if (result is EngineResult.Failure) {
                engineLog(LogSeverity.ERROR, "Settings", "Configuration export failed: ${result.error.userMessage}")
                return result
            }
            val summary = ExportSummary(
                ipRuleCount = ipRules.size,
                appRuleCount = appRules.size,
                bytesWritten = json.toByteArray(Charsets.UTF_8).size,
            )
            engineLog(
                LogSeverity.INFO,
                "Settings",
                "Configuration exported: ${summary.ipRuleCount} IP rule(s), ${summary.appRuleCount} app polic(ies), ${summary.bytesWritten} bytes.",
            )
            return EngineResult.Success(summary)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Log.w(TAG, "Export failed", error)
            engineLog(LogSeverity.ERROR, "Settings", "Configuration export failed: ${error.javaClass.simpleName}")
            return EngineResult.Failure(LocalFlowError.Storage("Could not export the configuration.", error.message))
        } finally {
            setApplying(false)
        }
    }

    override suspend fun importBundle(uri: Uri): EngineResult<ImportSummary> {
        setApplying(true)
        try {
            val read = bundleStore.readText(uri, Limits.MAX_IMPORT_BYTES)
            if (read is EngineResult.Failure) {
                engineLog(LogSeverity.ERROR, "Settings", "Configuration import failed: ${read.error.userMessage}")
                return read
            }
            val decodedResult = BundleCodec.decodeString((read as EngineResult.Success).value)
            if (decodedResult is EngineResult.Failure) {
                engineLog(LogSeverity.ERROR, "Settings", "Configuration import rejected: ${decodedResult.error.userMessage}")
                return decodedResult
            }
            val bundle = (decodedResult as EngineResult.Success).value
            val oldSettings = settingsRepository.current()
            val oldIpRules = ipRuleRepository.getAll()
            val oldAppRules = appRuleRepository.getAll()
            val rulesResult = configRepository.replaceRules(bundle.ipRules, bundle.appRules)
            if (rulesResult is EngineResult.Failure) {
                engineLog(LogSeverity.ERROR, "Settings", "Configuration import failed while replacing rules.")
                return rulesResult
            }
            try {
                settingsRepository.replaceAll(bundle.settings)
            } catch (error: Exception) {
                Log.e(TAG, "Settings restore failed; rolling back rule replacement", error)
                configRepository.replaceRules(oldIpRules, oldAppRules)
                runCatching { settingsRepository.replaceAll(oldSettings) }
                return EngineResult.Failure(
                    LocalFlowError.Storage("Could not restore imported settings. Existing configuration was restored.", error.message),
                )
            }
            val summary = ImportSummary(
                importedSettings = true,
                importedIpRules = bundle.ipRules.size,
                skippedIpRules = bundle.skippedIpRules,
                importedAppRules = bundle.appRules.size,
                skippedAppRules = bundle.skippedAppRules,
                skippedWindowsAppRules = bundle.skippedWindowsAppRules,
                truncatedAppRules = bundle.truncatedAppRules,
                repairs = bundle.repairs,
                warnings = bundle.warnings,
            )
            lastImportSummary = summary
            try {
                backgroundScheduler.schedule(bundle.settings.backgroundCheckMinutes)
            } catch (error: Exception) {
                Log.w(TAG, "Could not reschedule background check after import", error)
            }
            engineLog(
                LogSeverity.INFO,
                "Settings",
                "Configuration imported: ${summary.importedIpRules} IP rule(s), ${summary.importedAppRules} app polic(ies), " +
                    "${summary.skippedIpRules + summary.skippedAppRules + summary.skippedWindowsAppRules} skipped.",
            )
            reconcileNow("Configuration imported")
            return EngineResult.Success(summary)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Log.w(TAG, "Import failed", error)
            engineLog(LogSeverity.ERROR, "Settings", "Configuration import failed: ${error.javaClass.simpleName}")
            return EngineResult.Failure(LocalFlowError.Storage("Could not import the configuration.", error.message))
        } finally {
            setApplying(false)
        }
    }

    override suspend fun clearLogs(): EngineResult<Unit> {
        val result = logRepository.clear()
        if (result is EngineResult.Success) {
            engineLog(LogSeverity.INFO, "Logs", "LocalFlow logs cleared.")
            reconcileNow("Logs cleared")
        }
        return result
    }

    override suspend fun runBackgroundCheck(): EngineResult<Unit> {
        if (!started) start()
        engineLog(LogSeverity.INFO, "Background", "Periodic background check started.")
        val refresh = appCatalog.refresh()
        if (refresh is EngineResult.Failure) {
            engineLog(LogSeverity.WARN, "Background", "Application refresh failed: ${refresh.error.userMessage}")
        }
        reconcileNow("Periodic background check")
        engineLog(LogSeverity.INFO, "Background", "Periodic background check completed.")
        return EngineResult.Success(Unit)
    }

    override suspend fun exportLogs(uri: Uri): EngineResult<Unit> {
        setApplying(true)
        try {
            val text = logRepository.exportText()
            val result = bundleStore.writeText(uri, text)
            when (result) {
                is EngineResult.Success -> engineLog(LogSeverity.INFO, "Logs", "LocalFlow logs exported.")
                is EngineResult.Failure -> engineLog(LogSeverity.ERROR, "Logs", "Log export failed: ${result.error.userMessage}")
            }
            return result
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Log.w(TAG, "Log export failed", error)
            return EngineResult.Failure(LocalFlowError.Storage("Could not export LocalFlow logs.", error.message))
        } finally {
            setApplying(false)
        }
    }

    // ---- Guided setup and server connectivity ----

    override suspend fun setOnboardingStep(step: Int): EngineResult<Unit> = try {
        val state = onboardingRepository.setStep(step)
        publishOnboarding(state)
        EngineResult.Success(Unit)
    } catch (error: CancellationException) {
        throw error
    } catch (error: Exception) {
        Log.w(TAG, "Could not persist onboarding step", error)
        EngineResult.Failure(LocalFlowError.Storage("Could not save setup progress.", error.message))
    }

    override suspend fun markOnboardingStepCompleted(step: Int): EngineResult<Unit> = try {
        val state = onboardingRepository.markStepCompleted(step)
        publishOnboarding(state)
        EngineResult.Success(Unit)
    } catch (error: CancellationException) {
        throw error
    } catch (error: Exception) {
        Log.w(TAG, "Could not persist completed onboarding step", error)
        EngineResult.Failure(LocalFlowError.Storage("Could not save setup progress.", error.message))
    }

    override suspend fun saveOnboardingVpnChoice(choice: VpnUserChoice?): EngineResult<OnboardingState> = try {
        val state = onboardingRepository.saveVpnChoice(choice)
        publishOnboarding(state)
        engineLog(
            LogSeverity.INFO,
            "Setup",
            "VPN declaration saved: ${choice?.wire ?: "not selected"}. Actual VPN state always comes from Android network observation.",
        )
        EngineResult.Success(state)
    } catch (error: CancellationException) {
        throw error
    } catch (error: Exception) {
        Log.w(TAG, "Could not save VPN declaration", error)
        EngineResult.Failure(LocalFlowError.Storage("Could not save your VPN selection.", error.message))
    }

    override suspend fun saveSharingApp(packageName: String?, label: String?): EngineResult<OnboardingState> = try {
        if (packageName.isNullOrBlank()) {
            val state = onboardingRepository.saveSharingApp(null, null)
            publishOnboarding(state)
            EngineResult.Success(state)
        } else {
            val visible = appCatalog.snapshot.value.find(packageName) ?: appCatalog.lookupInstalled(packageName)
            if (visible == null) {
                EngineResult.Failure(
                    LocalFlowError.NotFound(
                        "The selected application is not installed or is not visible under Android package visibility rules.",
                    ),
                )
            } else {
                val state = onboardingRepository.saveSharingApp(visible.packageName, visible.label)
                publishOnboarding(state)
                engineLog(
                    LogSeverity.INFO,
                    "Setup",
                    "Sharing application selected: ${visible.label} (${visible.packageName}). Selection does not prove which network the app uses.",
                )
                EngineResult.Success(state)
            }
        }
    } catch (error: CancellationException) {
        throw error
    } catch (error: Exception) {
        Log.w(TAG, "Could not save sharing application", error)
        EngineResult.Failure(LocalFlowError.Storage("Could not save your sharing application selection.", error.message))
    }

    override suspend fun saveServerTarget(targetId: String?, draft: ServerTargetDraft): EngineResult<ServerTarget> = try {
        val result = onboardingRepository.saveServerTarget(targetId, draft)
        if (result is EngineResult.Success) {
            publishOnboarding(onboardingRepository.current())
            val target = result.value
            engineLog(
                LogSeverity.INFO,
                "Setup",
                "Server target saved: ${target.displayLabel} (${target.endpointLabel}, ${target.protocol.label}).",
            )
        }
        result
    } catch (error: CancellationException) {
        throw error
    } catch (error: Exception) {
        Log.w(TAG, "Could not save server target", error)
        EngineResult.Failure(LocalFlowError.Storage("Could not save the server address.", error.message))
    }

    override suspend fun selectServerTarget(id: String): EngineResult<Unit> = try {
        val result = onboardingRepository.selectServerTarget(id)
        if (result is EngineResult.Success) publishOnboarding(onboardingRepository.current())
        result
    } catch (error: CancellationException) {
        throw error
    } catch (error: Exception) {
        Log.w(TAG, "Could not select server target", error)
        EngineResult.Failure(LocalFlowError.Storage("Could not select the server target.", error.message))
    }

    override suspend fun deleteServerTarget(id: String): EngineResult<Unit> = try {
        val result = onboardingRepository.deleteServerTarget(id)
        if (result is EngineResult.Success) publishOnboarding(onboardingRepository.current())
        result
    } catch (error: CancellationException) {
        throw error
    } catch (error: Exception) {
        Log.w(TAG, "Could not delete server target", error)
        EngineResult.Failure(LocalFlowError.Storage("Could not delete the server target.", error.message))
    }

    override suspend fun runServerConnectivityTest(
        targetId: String?,
        onProgress: (ServerTestProgress) -> Unit,
    ): EngineResult<ServerConnectivityReport> {
        val state = try {
            onboardingRepository.current()
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            return EngineResult.Failure(LocalFlowError.Storage("Could not read the saved server configuration.", error.message))
        }
        val target = if (targetId != null) {
            state.serverTargets.firstOrNull { it.id == targetId }
        } else {
            state.activeServerTarget
        }
        if (target == null) {
            return EngineResult.Failure(
                LocalFlowError.NotFound("No server target is configured. Add a server address before running the connection test."),
            )
        }
        val timeout = try {
            settingsRepository.current().diagnosticTimeoutMs
                .coerceIn(Limits.MIN_DIAGNOSTIC_TIMEOUT_MS, Limits.MAX_DIAGNOSTIC_TIMEOUT_MS)
        } catch (_: Exception) {
            Limits.DEFAULT_DIAGNOSTIC_TIMEOUT_MS
        }
        return try {
            val report = probeRunner.testServer(
                request = ServerConnectivityRequest(host = target.host, port = target.port, timeoutMs = timeout),
                onProgress = onProgress,
            )
            try {
                val updated = onboardingRepository.saveLastTestReport(report)
                publishOnboarding(updated)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.w(TAG, "Could not persist server connectivity report", error)
            }
            engineLog(
                LogSeverity.INFO,
                "Setup",
                "Server connectivity test finished for ${target.endpointLabel}: ${report.outcome.wire}. " +
                    "Wi-Fi reachable=${report.wifiReachable}; default reachable=${report.defaultPath.success}; VPN observed=${report.vpnObserved}.",
            )
            EngineResult.Success(report)
        } catch (error: CancellationException) {
            engineLog(LogSeverity.INFO, "Setup", "Server connectivity test cancelled for ${target.endpointLabel}.")
            throw error
        } catch (error: Exception) {
            Log.e(TAG, "Server connectivity test failed", error)
            engineLog(LogSeverity.ERROR, "Setup", "Server connectivity test failed: ${error.javaClass.simpleName}.")
            EngineResult.Failure(LocalFlowError.Probe("The connection test could not be completed.", error.message))
        }
    }

    override suspend fun completeOnboarding(): EngineResult<Unit> = try {
        val state = onboardingRepository.completeOnboarding()
        publishOnboarding(state)
        engineLog(LogSeverity.INFO, "Setup", "Setup completed.")
        EngineResult.Success(Unit)
    } catch (error: CancellationException) {
        throw error
    } catch (error: Exception) {
        Log.w(TAG, "Could not complete onboarding", error)
        EngineResult.Failure(LocalFlowError.Storage("Could not save setup completion.", error.message))
    }

    override suspend fun skipOnboarding(): EngineResult<Unit> = try {
        val state = onboardingRepository.skipOnboarding()
        publishOnboarding(state)
        engineLog(LogSeverity.INFO, "Setup", "Setup skipped; saved selections were kept.")
        EngineResult.Success(Unit)
    } catch (error: CancellationException) {
        throw error
    } catch (error: Exception) {
        Log.w(TAG, "Could not skip onboarding", error)
        EngineResult.Failure(LocalFlowError.Storage("Could not save setup status.", error.message))
    }

    override suspend fun resetSetup(): EngineResult<Unit> = try {
        val state = onboardingRepository.resetSetup()
        publishOnboarding(state)
        engineLog(LogSeverity.INFO, "Setup", "Setup state reset. IP rules, app policies, settings, and diagnostics history were not cleared.")
        EngineResult.Success(Unit)
    } catch (error: CancellationException) {
        throw error
    } catch (error: Exception) {
        Log.w(TAG, "Could not reset setup", error)
        EngineResult.Failure(LocalFlowError.Storage("Could not reset setup.", error.message))
    }

    private suspend fun publishOnboarding(state: OnboardingState) {
        _view.update { it.copy(onboarding = state) }
    }

    // ---- Reconciliation ----

    private fun requestReconcile(reason: String) {
        reconcileRequests.tryEmit(reason)
    }

    private suspend fun reconcileNow(reason: String) {
        reconcileMutex.withLock {
            try {
                reconcileLocked(reason)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.e(TAG, "Reconcile failed: $reason", error)
                _view.update {
                    it.copy(
                        isLoading = false,
                        isRefreshing = false,
                        engineError = "LocalFlow could not refresh its state: ${error.javaClass.simpleName}.",
                    )
                }
            }
        }
    }

    private suspend fun reconcileLocked(reason: String) {
        _view.update { it.copy(isRefreshing = true) }
        val settings = settingsRepository.current()
        val ipRules = ipRuleRepository.getAll()
        val appRules = appRuleRepository.getAll()
        val network = networkSource.observation.value
        val catalog = appCatalog.snapshot.value
        val history = diagnosticHistoryRepository.recent(Limits.DIAGNOSTIC_HISTORY_LIMIT)
        val logs = logRepository.recent(Limits.LOG_RING_LIMIT)
        val onboarding = onboardingRepository.current()
        val logLevel = settings.logLevel
        val installedPackages = catalog.entries.map { it.packageName }.toSet()
        val vpnPlan = compileVpnPlan(settings, appRules, installedPackages)
        var vpnRuntime = vpnControl.runtime.value
        if (settings.operatingMode != OperatingMode.LOCALFLOW_VPN) {
            if (vpnRuntime.session != VpnSessionState.DISCONNECTED) {
                val stopped = vpnControl.disconnect("LocalFlow VPN stopped: Monitor Mode is selected")
                when (stopped) {
                    is EngineResult.Success -> {
                        vpnRuntime = stopped.value
                        logWithThreshold(
                            logLevel,
                            LogSeverity.INFO,
                            "VPN",
                            "LocalFlow VPN disconnected because Monitor Mode is selected.",
                        )
                    }
                    is EngineResult.Failure -> {
                        vpnRuntime = vpnControl.runtime.value
                        logWithThreshold(
                            logLevel,
                            LogSeverity.WARN,
                            "VPN",
                            "Could not stop LocalFlow VPN after switching to Monitor Mode: ${stopped.error.userMessage}",
                        )
                    }
                }
            }
            previousVpnPlanFingerprint = null
        } else {
            val modeChanged = previousOperatingModeForVpn != OperatingMode.LOCALFLOW_VPN
            val planChanged = previousVpnPlanFingerprint != null && previousVpnPlanFingerprint != vpnPlan.fingerprint
            if (!modeChanged && planChanged &&
                (vpnRuntime.session.isActive || vpnRuntime.session == VpnSessionState.BLOCKED_OR_FAILED)
            ) {
                when (val applied = vpnControl.applyPlan(vpnPlan)) {
                    is EngineResult.Success -> {
                        vpnRuntime = applied.value
                        logWithThreshold(
                            logLevel,
                            LogSeverity.INFO,
                            "VPN",
                            "Updated policy applied to LocalFlow VPN interface plan.",
                        )
                    }
                    is EngineResult.Failure -> {
                        vpnRuntime = vpnControl.runtime.value
                        logWithThreshold(
                            logLevel,
                            LogSeverity.WARN,
                            "VPN",
                            "Could not apply the updated policy to LocalFlow VPN: ${applied.error.userMessage}",
                        )
                    }
                }
            }
            previousVpnPlanFingerprint = vpnPlan.fingerprint
        }
        previousOperatingModeForVpn = settings.operatingMode
        logVpnRuntimeTransitions(logLevel, vpnRuntime)
        val vpn = VpnObservationClassifier.classify(
            snapshot = network,
            localFlowVpnActive = vpnRuntime.session.isActive,
        )

        if (catalog.refreshedAtEpochMs != lookupCacheStamp) {
            lookupCache.clear()
            lookupCacheStamp = catalog.refreshedAtEpochMs
        }
        val catalogByPackage = catalog.entries.associateBy { it.packageName }

        val ipRuleViews = ipRules.map { rule ->
            val latest = latestMatchingDiagnostic(history, rule)
            IpRuleView(
                rule = rule,
                evaluation = StatusClassifier.classifyIpRule(rule, settings.operatingMode, latest, vpnRuntime),
                latestDiagnostic = latest,
            )
        }
        val appRuleViews = appRules.map { rule ->
            val installed = catalogByPackage[rule.packageName] ?: lookupInstalledCached(rule.packageName)
            val inspection = BaselineInspector.inspect(rule, installed)
            AppRuleView(
                rule = rule,
                evaluation = StatusClassifier.classifyAppRule(
                    rule = rule,
                    mode = settings.operatingMode,
                    inspection = inspection,
                    network = network,
                    vpn = vpn,
                    localFlowVpnAvailable = vpnRuntime.engineAvailable,
                    vpnRuntime = vpnRuntime,
                    activePlan = vpnPlan,
                    ownPackageName = context.packageName,
                    lockdownEnabled = vpnRuntime.lockdownEnabled,
                ),
                installedApp = installed,
            )
        }
        val ipSummary = StatusClassifier.summarizeIp(ipRuleViews)
        val appSummary = StatusClassifier.summarizeApps(appRuleViews)

        logConfigurationTransitions(logLevel, ipRuleViews, appRuleViews)
        logNetworkTransitions(logLevel, network, vpn, settings)
        logCatalogErrors(logLevel, catalog.lastError)

        reconcileCount++
        val fingerprint = FailureFingerprint.compute(
            EngineView(ipRuleViews = ipRuleViews, appRuleViews = appRuleViews),
        )
        val view = EngineView(
            isLoading = false,
            operatingMode = settings.operatingMode,
            localFlowVpnAvailable = vpnRuntime.engineAvailable,
            settings = settings,
            network = network,
            vpn = vpn,
            vpnRuntime = vpnRuntime,
            vpnPlan = vpnPlan,
            onboarding = onboarding,
            ipRuleViews = ipRuleViews,
            ipSummary = ipSummary,
            appRuleViews = appRuleViews,
            appSummary = appSummary,
            catalog = catalog,
            installedApps = catalog.entries,
            diagnosticHistory = history,
            latestDiagnostic = history.firstOrNull(),
            activity = buildActivity(logs),
            logs = logs,
            lastReconcileEpochMs = System.currentTimeMillis(),
            lastNetworkChangeEpochMs = lastNetworkChangeEpochMs,
            reconcileReason = reason,
            reconcileCount = reconcileCount,
            engineError = network.error ?: catalog.lastError,
            isRefreshing = false,
            isApplying = applying,
            lastImportSummary = lastImportSummary,
        )
        _view.value = view
        handleAlerts(settings, view, fingerprint, logLevel)
    }

    private suspend fun lookupInstalledCached(packageName: String): com.localflow.android.model.InstalledApp? {
        if (lookupCache.containsKey(packageName)) return lookupCache[packageName]
        val installed = appCatalog.lookupInstalled(packageName)
        lookupCache[packageName] = installed
        return installed
    }

    private suspend fun handleAlerts(settings: Settings, view: EngineView, fingerprint: String, logLevel: String) {
        val stored = try {
            settingsRepository.getLastNotifiedFingerprint()
        } catch (_: Exception) {
            null
        }
        if (!settings.notifyOnFailure) {
            if (!stored.isNullOrEmpty()) {
                runCatching { settingsRepository.setLastNotifiedFingerprint("") }
            }
            return
        }
        if (fingerprint.isEmpty()) {
            if (!stored.isNullOrEmpty()) {
                runCatching { settingsRepository.setLastNotifiedFingerprint("") }
            }
            return
        }
        if (!AlertDecider.shouldNotify(stored, fingerprint, settings.notifyOnFailure)) {
            return
        }
        val body = buildAlertBody(view)
        val deliveredOrHandled = try {
            alertNotifier.notifyFailure(
                fingerprint = fingerprint,
                title = "LocalFlow needs attention",
                body = body,
            )
        } catch (error: Exception) {
            Log.w(TAG, "Notification attempt failed", error)
            false
        }
        if (deliveredOrHandled) {
            lastDeferredAlertFingerprint = null
            runCatching { settingsRepository.setLastNotifiedFingerprint(fingerprint) }
            logWithThreshold(logLevel, LogSeverity.WARN, "Alerts", "Failure alert posted for managed configuration issues.")
        } else {
            if (lastDeferredAlertFingerprint != fingerprint) {
                lastDeferredAlertFingerprint = fingerprint
                logWithThreshold(
                    logLevel,
                    LogSeverity.WARN,
                    "Alerts",
                    "Failure alert was not posted because notification permission is unavailable.",
                )
                _messages.tryEmit(
                    UiMessage(
                        id = messageIds.incrementAndGet(),
                        text = "Notifications are unavailable or disabled. $body",
                        kind = UiMessageKind.WARNING,
                    ),
                )
            }
        }
    }

    private fun buildAlertBody(view: EngineView): String {
        val parts = buildList {
            if (view.ipSummary.failing > 0) add("${view.ipSummary.failing} IP rule(s) failing")
            if (view.appSummary.failures > 0) add("${view.appSummary.failures} app policy(ies) blocked or failing")
            if (view.appSummary.needsReview > 0) add("${view.appSummary.needsReview} app baseline(s) need review")
            if (view.appSummary.missing > 0) add("${view.appSummary.missing} managed app(s) missing")
        }
        return if (parts.isEmpty()) {
            "Managed configuration needs attention. Open LocalFlow to review."
        } else {
            parts.joinToString("; ") + ". Open LocalFlow to review."
        }
    }

    private fun logConfigurationTransitions(
        logLevel: String,
        ipRuleViews: List<IpRuleView>,
        appRuleViews: List<AppRuleView>,
    ) {
        val firstRun = previousIpStatuses.isEmpty() && previousAppStatuses.isEmpty() && reconcileCount == 0L
        ipRuleViews.forEach { view ->
            val previous = previousIpStatuses.put(view.rule.id, view.evaluation.status)
            if (!firstRun && previous != null && previous != view.evaluation.status) {
                val severity = if (view.evaluation.status == RuleStatus.BLOCKED_OR_FAILED) LogSeverity.WARN else LogSeverity.INFO
                logWithThreshold(
                    logLevel,
                    severity,
                    "IP rules",
                    "${view.rule.name}: status changed ${previous.wire} → ${view.evaluation.status.wire}.",
                )
            }
        }
        appRuleViews.forEach { view ->
            val previous = previousAppStatuses.put(view.rule.id, view.evaluation.status)
            if (!firstRun && previous != null && previous != view.evaluation.status) {
                val severity = if (view.evaluation.status == RuleStatus.BLOCKED_OR_FAILED) LogSeverity.WARN else LogSeverity.INFO
                logWithThreshold(
                    logLevel,
                    severity,
                    "App policies",
                    "${view.rule.name}: status changed ${previous.wire} → ${view.evaluation.status.wire}.",
                )
            }
        }
        val currentIpIds = ipRuleViews.map { it.rule.id }.toSet()
        previousIpStatuses.keys.retainAll(currentIpIds)
        val currentAppIds = appRuleViews.map { it.rule.id }.toSet()
        previousAppStatuses.keys.retainAll(currentAppIds)
    }

    private fun logNetworkTransitions(
        logLevel: String,
        network: com.localflow.android.model.NetworkSnapshot,
        vpn: com.localflow.android.model.VpnObservation,
        settings: Settings,
    ) {
        val defaultLabel = network.defaultNetwork?.selectorLabel ?: "none"
        val labels = network.networks.joinToString(", ") { "${it.transport.name}${if (it.isDefault) "*" else ""}" }
        val signature = "default=${network.defaultNetworkKey};$labels"
        if (previousNetworkSignature != null && signature != previousNetworkSignature) {
            lastNetworkChangeEpochMs = System.currentTimeMillis()
        }
        if (previousNetworkSignature == null) {
            logWithThreshold(
                logLevel,
                LogSeverity.INFO,
                "Network",
                "Network observation started in ${settings.operatingMode.displayName}: default $defaultLabel; " +
                    "${network.networks.size} observed network(s)${if (labels.isNotEmpty()) " [$labels]" else ""}.",
            )
        } else if (signature != previousNetworkSignature) {
            logWithThreshold(
                logLevel,
                LogSeverity.INFO,
                "Network",
                "Network state changed: default $defaultLabel; " +
                    "${network.networks.size} observed network(s)${if (labels.isNotEmpty()) " [$labels]" else ""}.",
            )
        }
        previousNetworkSignature = signature
        val networkError = network.error
        if (networkError != null && networkError != previousNetworkError) {
            logWithThreshold(logLevel, LogSeverity.WARN, "Network", networkError)
        }
        previousNetworkError = networkError

        val vpnSignature = "${vpn.vpnTransportObserved}:${vpn.owner}:${vpn.defaultNetworkIsVpn}"
        if (previousVpnSignature != null && vpnSignature != previousVpnSignature) {
            lastNetworkChangeEpochMs = System.currentTimeMillis()
        }
        if (previousVpnSignature == null) {
            if (vpn.vpnTransportObserved) {
                logWithThreshold(
                    logLevel,
                    LogSeverity.WARN,
                    "VPN detection",
                    "VPN transport observed via Android network capabilities. Provider is not exposed to LocalFlow; routing is not controlled.",
                )
            }
        } else if (vpnSignature != previousVpnSignature) {
            if (vpn.vpnTransportObserved) {
                logWithThreshold(
                    logLevel,
                    LogSeverity.WARN,
                    "VPN detection",
                    "VPN transport observed (${if (vpn.defaultNetworkIsVpn) "default network" else "non-default network"}). " +
                        "Provider is not exposed to LocalFlow; routing is not controlled.",
                )
            } else {
                logWithThreshold(logLevel, LogSeverity.INFO, "VPN detection", "VPN transport no longer observed.")
            }
        }
        previousVpnSignature = vpnSignature
    }

    private fun logVpnRuntimeTransitions(logLevel: String, runtime: VpnRuntimeSnapshot) {
        if (previousVpnSession == runtime.session) return
        val previous = previousVpnSession
        previousVpnSession = runtime.session
        if (previous == null) return
        when (runtime.session) {
            VpnSessionState.ESTABLISHED -> logWithThreshold(
                logLevel,
                LogSeverity.INFO,
                "VPN",
                "LocalFlow VPN interface established: ${runtime.activePlanSummary ?: "plan active"} (revision ${runtime.activePlanRevision}).",
            )
            VpnSessionState.BLOCKED_OR_FAILED -> logWithThreshold(
                logLevel,
                LogSeverity.WARN,
                "VPN",
                "LocalFlow VPN blocked or failed: ${runtime.lastError ?: runtime.lastEvent}",
            )
            VpnSessionState.DISCONNECTED -> if (previous.isActive) {
                logWithThreshold(
                    logLevel,
                    LogSeverity.WARN,
                    "VPN",
                    "LocalFlow VPN disconnected: ${runtime.lastError ?: runtime.lastEvent}",
                )
            }
            else -> Unit
        }
    }

    private fun logCatalogErrors(logLevel: String, error: String?) {
        // Catalog errors are surfaced through the view's engineError; log once when they appear.
        val previous = previousCatalogError
        if (error != null && error != previous) {
            logWithThreshold(logLevel, LogSeverity.WARN, "Catalog", error)
        }
        previousCatalogError = error
    }

    private var previousCatalogError: String? = null

    private fun latestMatchingDiagnostic(history: List<DiagnosticReport>, rule: IpRule): DiagnosticReport? =
        history.firstOrNull { report ->
            report.destination == rule.ip &&
                (rule.port == null || report.port == rule.port)
        }

    private fun buildActivity(logs: List<LogEntry>): List<ActivityItem> =
        logs.asReversed()
            .filter { it.severity.ordinal >= LogSeverity.INFO.ordinal }
            .take(20)
            .map { entry ->
                ActivityItem(
                    timestampEpochMs = entry.timestampEpochMs,
                    severity = entry.severity,
                    message = "${entry.component}: ${entry.event}",
                )
            }

    private fun setApplying(value: Boolean) {
        applying = value
        _view.update { it.copy(isApplying = value) }
    }

    private suspend fun engineLog(severity: LogSeverity, component: String, event: String, detail: String? = null) {
        val level = try {
            settingsRepository.current().logLevel
        } catch (_: Exception) {
            "info"
        }
        logWithThreshold(level, severity, component, event, detail)
    }

    private fun logWithThreshold(
        configuredLevel: String,
        severity: LogSeverity,
        component: String,
        event: String,
        detail: String? = null,
    ) {
        if (severity.passes(configuredLevel)) {
            logRepository.log(severity, component, event, detail)
        }
    }

    private companion object {
        const val TAG = "LocalFlowEngine"
    }
}
