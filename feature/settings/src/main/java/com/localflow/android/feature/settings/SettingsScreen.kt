package com.localflow.android.feature.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.localflow.android.common.EngineResult
import com.localflow.android.common.TimeFormatter
import com.localflow.android.designsystem.LfBadge
import com.localflow.android.designsystem.LfBanner
import com.localflow.android.designsystem.LfBannerKind
import com.localflow.android.designsystem.LfCard
import com.localflow.android.designsystem.LfDialog
import com.localflow.android.designsystem.LfDivider
import com.localflow.android.designsystem.LfEmptyState
import com.localflow.android.designsystem.LfInfoRow
import com.localflow.android.designsystem.LfLoadingState
import com.localflow.android.designsystem.LfMessageEffect
import com.localflow.android.designsystem.LfMonoFamily
import com.localflow.android.designsystem.LfPalette
import com.localflow.android.designsystem.LfPrimaryButton
import com.localflow.android.designsystem.LfScreenHeader
import com.localflow.android.designsystem.LfSecondaryButton
import com.localflow.android.designsystem.LfSectionHeader
import com.localflow.android.designsystem.LfSelectField
import com.localflow.android.designsystem.LfSelectOption
import com.localflow.android.designsystem.LfSelectableRow
import com.localflow.android.designsystem.LfSwitch
import com.localflow.android.designsystem.LfTextButton
import com.localflow.android.designsystem.R
import com.localflow.android.model.EngineView
import com.localflow.android.model.ImportSummary
import com.localflow.android.model.LogEntry
import com.localflow.android.model.LogSeverity
import com.localflow.android.model.OperatingMode
import com.localflow.android.model.Settings
import com.localflow.android.model.TunnelScope
import com.localflow.android.model.UiMessageKind
import kotlinx.coroutines.launch

@Composable
fun SettingsScreen(
    appVersion: String,
    notificationsGranted: Boolean,
    onRequestNotificationPermission: () -> Unit,
    onOpenNotificationSettings: () -> Unit,
    onOpenSetup: (Int) -> Unit = {},
    viewModel: SettingsViewModel = hiltViewModel(),
) {
    val view by viewModel.view.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()
    LfMessageEffect(message, viewModel::consumeMessage)

    val scope = rememberCoroutineScope()
    var busyAction by remember { mutableStateOf<String?>(null) }
    var importConfirmOpen by rememberSaveable { mutableStateOf(false) }
    var importSummary by remember { mutableStateOf<ImportSummary?>(null) }
    var clearLogsOpen by rememberSaveable { mutableStateOf(false) }
    var resetSetupOpen by rememberSaveable { mutableStateOf(false) }

    val exportConfigLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        if (uri != null) {
            scope.launch {
                busyAction = "export"
                try {
                    when (val result = viewModel.exportBundle(uri)) {
                        is EngineResult.Success -> viewModel.notify(
                            "Configuration exported: ${result.value.ipRuleCount} IP rule(s), " +
                                "${result.value.appRuleCount} app polic(ies), ${result.value.bytesWritten} bytes.",
                            UiMessageKind.SUCCESS,
                        )
                        is EngineResult.Failure -> viewModel.notify(result.error.userMessage)
                    }
                } finally {
                    busyAction = null
                }
            }
        }
    }
    val importConfigLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            scope.launch {
                busyAction = "import"
                try {
                    when (val result = viewModel.importBundle(uri)) {
                        is EngineResult.Success -> importSummary = result.value
                        is EngineResult.Failure -> viewModel.notify(result.error.userMessage)
                    }
                } finally {
                    busyAction = null
                }
            }
        }
    }
    val exportLogsLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/plain"),
    ) { uri ->
        if (uri != null) {
            scope.launch {
                busyAction = "logs"
                try {
                    when (val result = viewModel.exportLogs(uri)) {
                        is EngineResult.Success -> viewModel.notify("LocalFlow logs exported.", UiMessageKind.SUCCESS)
                        is EngineResult.Failure -> viewModel.notify(result.error.userMessage)
                    }
                } finally {
                    busyAction = null
                }
            }
        }
    }

    Box(modifier = Modifier.fillMaxSize().background(LfPalette.Background)) {
        if (view.isLoading) {
            LfLoadingState(modifier = Modifier.align(Alignment.Center), label = "Loading settings…")
            return@Box
        }
        val settings = view.settings
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            LfScreenHeader(
                title = "Settings",
                subtitle = "Local behavior, bundles, and logs · v$appVersion · Monitor Mode build",
            )

            OperatingModeCard(settings = settings, onSelectMode = viewModel::selectOperatingMode)
            SetupAssistantCard(
                view = view,
                onOpenSetup = onOpenSetup,
                onResetSetup = { resetSetupOpen = true },
            )
            BehaviorCard(
                settings = settings,
                notificationsGranted = notificationsGranted,
                onUpdate = viewModel::updateSetting,
                onRequestNotificationPermission = onRequestNotificationPermission,
                onOpenNotificationSettings = onOpenNotificationSettings,
                onSelectTunnelScope = viewModel::selectTunnelScope,
            )
            BundleCard(
                view = view,
                busyAction = busyAction,
                onExport = {
                    if (busyAction == null) exportConfigLauncher.launch("localflow-config.json")
                },
                onImport = {
                    if (busyAction == null) importConfirmOpen = true
                },
            )
            LogsCard(
                view = view,
                busyAction = busyAction,
                onExportLogs = {
                    if (busyAction == null) exportLogsLauncher.launch("localflow-logs.txt")
                },
                onClearLogs = { clearLogsOpen = true },
            )
            AboutCard(appVersion = appVersion)
            Spacer(Modifier.height(8.dp))
        }
    }

    if (importConfirmOpen) {
        LfDialog(
            title = "Import configuration?",
            subtitle = "The selected LocalFlow bundle will replace saved rules and settings on this device.",
            onDismiss = { importConfirmOpen = false },
            confirmLabel = "Choose file",
            onConfirm = {
                importConfirmOpen = false
                importConfigLauncher.launch(arrayOf("*/*"))
            },
            content = {
                Text(
                    text = "LocalFlow validates and decodes the whole file before replacing anything. Invalid entries are skipped and reported, Windows executable app rules are skipped with a count, and any operating mode is normalized to Monitor Mode. Runtime status, logs, and diagnostic history are never part of a bundle.",
                    style = MaterialTheme.typography.bodySmall,
                    color = LfPalette.MutedText,
                )
            },
        )
    }

    importSummary?.let { summary ->
        ImportSummaryDialog(summary = summary, onDismiss = { importSummary = null })
    }

    if (clearLogsOpen) {
        ClearLogsDialog(
            onDismiss = { clearLogsOpen = false },
            onConfirm = { viewModel.clearLogs() },
            onCleared = {
                clearLogsOpen = false
                viewModel.notify("LocalFlow logs cleared.", UiMessageKind.SUCCESS)
            },
        )
    }

    if (resetSetupOpen) {
        LfDialog(
            title = "Reset setup?",
            subtitle = "This clears setup progress, the VPN choice, the selected sharing application, saved server targets, and the last setup test result.",
            onDismiss = { resetSetupOpen = false },
            confirmLabel = "Reset setup",
            destructive = true,
            onConfirm = {
                resetSetupOpen = false
                viewModel.resetSetup()
            },
            content = {
                Text(
                    text = "IP rules, app policies, LocalFlow settings, logs, and diagnostic history are NOT deleted. You can also keep your configuration and simply rerun individual setup steps.",
                    style = MaterialTheme.typography.bodySmall,
                    color = LfPalette.MutedText,
                )
            },
        )
    }
}

@Composable
private fun SetupAssistantCard(
    view: EngineView,
    onOpenSetup: (Int) -> Unit,
    onResetSetup: () -> Unit,
) {
    val onboarding = view.onboarding
    val statusLabel = when {
        onboarding.completed -> "COMPLETED"
        onboarding.skipped -> "SKIPPED"
        onboarding.isConfigured -> "IN PROGRESS"
        else -> "NOT STARTED"
    }
    val statusColor = when {
        onboarding.completed -> LfPalette.Success
        onboarding.skipped -> LfPalette.Warning
        onboarding.isConfigured -> LfPalette.Cyan
        else -> LfPalette.FaintText
    }
    LfCard(modifier = Modifier.fillMaxWidth()) {
        LfSectionHeader(
            title = "Setup Assistant",
            subtitle = "Reopen any guided setup step without deleting saved configuration",
            trailing = { LfBadge(text = statusLabel, color = statusColor) },
        )
        Spacer(Modifier.height(8.dp))
        LfInfoRow("VPN choice", onboarding.vpnChoice?.title ?: "Not selected")
        LfInfoRow("Sharing app", onboarding.selectedAppLabel ?: "Not selected")
        LfInfoRow("Server", onboarding.activeServerTarget?.endpointLabel ?: "Not configured", monospace = onboarding.activeServerTarget != null)
        LfInfoRow("Last test", onboarding.lastTestReport?.headline ?: "Not tested")
        onboarding.lastUpdatedEpochMs?.let { updated ->
            LfInfoRow("Updated", TimeFormatter.formatDateTime(updated))
        }
        Spacer(Modifier.height(8.dp))
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            LfPrimaryButton(text = "Run setup again", onClick = { onOpenSetup(0) })
            LfSecondaryButton(text = "VPN selection", onClick = { onOpenSetup(1) })
            LfSecondaryButton(text = "Sharing app", onClick = { onOpenSetup(3) })
            LfSecondaryButton(text = "Server address", onClick = { onOpenSetup(4) })
            LfSecondaryButton(text = "Connection test", onClick = { onOpenSetup(5) })
            LfSecondaryButton(text = "Setup results", onClick = { onOpenSetup(6) })
        }
        Spacer(Modifier.height(4.dp))
        LfTextButton(text = "Reset setup…", onClick = onResetSetup, color = LfPalette.Danger)
    }
}

@Composable
private fun OperatingModeCard(settings: Settings, onSelectMode: (OperatingMode) -> Unit) {
    LfCard(modifier = Modifier.fillMaxWidth()) {
        LfSectionHeader(
            title = "Operating mode",
            subtitle = "Only Monitor Mode is available in this build",
            trailing = {
                LfBadge("MONITOR MODE", LfPalette.Cyan)
            },
        )
        Spacer(Modifier.height(8.dp))
        LfSelectableRow(
            title = "Monitor Mode",
            subtitle = "Observes network state through ConnectivityManager, stores IP rules and app policies as configuration, and runs real bound-socket TCP diagnostics. No VpnService is started and no VPN consent is requested.",
            selected = settings.operatingMode == OperatingMode.MONITOR,
            onClick = { onSelectMode(OperatingMode.MONITOR) },
            trailing = { LfBadge("ACTIVE", LfPalette.Success) },
        )
        Spacer(Modifier.height(6.dp))
        LfSelectableRow(
            title = "LocalFlow VPN Mode",
            subtitle = "Not available in this build. It requires a reviewed upstream tunnel engine, and starting LocalFlow's VpnService would replace an existing VPN connection.",
            selected = false,
            onClick = { onSelectMode(OperatingMode.LOCALFLOW_VPN) },
            trailing = { LfBadge("NOT AVAILABLE", LfPalette.FaintText) },
        )
        Spacer(Modifier.height(8.dp))
        LfBanner(
            text = "LocalFlow does not create a drop-only TUN interface, request VPN consent, use root/su/iptables, or claim route enforcement. Saved rules and policies remain CONFIGURED, PLANNED, or DISABLED.",
            kind = LfBannerKind.WARNING,
        )
    }
}

@Composable
private fun BehaviorCard(
    settings: Settings,
    notificationsGranted: Boolean,
    onUpdate: ((Settings) -> Settings) -> Unit,
    onRequestNotificationPermission: () -> Unit,
    onOpenNotificationSettings: () -> Unit,
    onSelectTunnelScope: (TunnelScope) -> Unit,
) {
    LfCard(modifier = Modifier.fillMaxWidth()) {
        LfSectionHeader(
            title = "Behavior",
            subtitle = "Changes are saved immediately to local DataStore",
        )
        Spacer(Modifier.height(10.dp))
        LfSelectField(
            label = "Log level",
            selectedLabel = settings.logLevel,
            options = listOf(
                LfSelectOption("debug", "debug", "Everything, including diagnostic path details."),
                LfSelectOption("info", "info", "Default: network changes, configuration actions, diagnostics."),
                LfSelectOption("warn", "warn", "Warnings and errors only."),
                LfSelectOption("error", "error", "Errors only."),
            ),
            onSelect = { value -> onUpdate { it.copy(logLevel = value) } },
            supportingText = "Applies to new log entries. Existing buffered entries stay visible until cleared.",
        )
        Spacer(Modifier.height(10.dp))
        LfSelectField(
            label = "Foreground refresh interval",
            selectedLabel = "${settings.foregroundPollSeconds} s",
            options = listOf(5, 10, 15, 30, 60).map { seconds ->
                LfSelectOption(seconds.toString(), "$seconds seconds")
            },
            onSelect = { value -> value.toIntOrNull()?.let { seconds -> onUpdate { it.copy(foregroundPollSeconds = seconds) } } },
            supportingText = "ConnectivityManager callbacks update immediately; this interval adds a periodic reconcile while the process is alive.",
        )
        Spacer(Modifier.height(10.dp))
        LfSelectField(
            label = "Background check interval",
            selectedLabel = "${settings.backgroundCheckMinutes} min",
            options = listOf(15, 30, 60, 120).map { minutes ->
                LfSelectOption(minutes.toString(), "$minutes minutes")
            },
            onSelect = { value -> value.toIntOrNull()?.let { minutes -> onUpdate { it.copy(backgroundCheckMinutes = minutes) } } },
            supportingText = "WorkManager best-effort periodic work. Android may batch, delay, or defer it; LocalFlow does not run a foreground service.",
        )
        Spacer(Modifier.height(10.dp))
        LfSelectField(
            label = "Default diagnostic timeout",
            selectedLabel = "${settings.diagnosticTimeoutMs} ms",
            options = listOf(1000, 2000, 3000, 5000, 8000).map { ms ->
                LfSelectOption(ms.toString(), "$ms ms (${ms / 1000} s)")
            },
            onSelect = { value -> value.toIntOrNull()?.let { ms -> onUpdate { it.copy(diagnosticTimeoutMs = ms) } } },
            supportingText = "Used as the initial timeout in Diagnostics; the engine clamps values to 500–10000 ms.",
        )
        Spacer(Modifier.height(10.dp))
        LfSwitchRow(
            title = "UDP observation probe by default",
            subtitle = "Pre-fills the optional UDP send in Diagnostics. A successful send is never treated as reachability or service proof.",
            checked = settings.udpProbeDefaultEnabled,
            onCheckedChange = { value -> onUpdate { it.copy(udpProbeDefaultEnabled = value) } },
        )
        Spacer(Modifier.height(8.dp))
        LfDivider()
        Spacer(Modifier.height(8.dp))
        LfSwitchRow(
            title = "Notify on configuration failures",
            subtitle = "Best-effort alert when failing rules, missing managed apps, or baseline changes appear. Deduplicated by failure fingerprint.",
            checked = settings.notifyOnFailure,
            onCheckedChange = { value -> onUpdate { it.copy(notifyOnFailure = value) } },
        )
        Spacer(Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            LfBadge(
                text = if (notificationsGranted) "NOTIFICATION PERMISSION GRANTED" else "NOTIFICATION PERMISSION NOT GRANTED",
                color = if (notificationsGranted) LfPalette.Success else LfPalette.Warning,
            )
        }
        if (!notificationsGranted) {
            Spacer(Modifier.height(8.dp))
            LfBanner(
                text = "Android 13+ requires POST_NOTIFICATIONS for alerts. Without it LocalFlow keeps in-app messages and logs, and defers alerts until permission is granted.",
                kind = LfBannerKind.WARNING,
                title = "Notifications are not permitted",
                actionLabel = "Allow notifications",
                onAction = onRequestNotificationPermission,
            )
        }
        Spacer(Modifier.height(6.dp))
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            LfSecondaryButton(
                text = "Request notification permission",
                onClick = onRequestNotificationPermission,
                icon = painterResource(R.drawable.ic_notifications),
            )
            LfSecondaryButton(
                text = "Open notification settings",
                onClick = onOpenNotificationSettings,
            )
        }
        Spacer(Modifier.height(8.dp))
        LfDivider()
        Spacer(Modifier.height(8.dp))
        LfSwitchRow(
            title = "Auto-recovery (compatibility)",
            subtitle = "Compatibility value from the Windows configuration. Monitor Mode does not install recovery tasks, restart VPN services, or change routes.",
            checked = settings.autoRecovery,
            onCheckedChange = { value -> onUpdate { it.copy(autoRecovery = value) } },
        )
        Spacer(Modifier.height(8.dp))
        LfSelectField(
            label = "Tunnel scope (compatibility)",
            selectedLabel = "ALL_EXCEPT_WI_FI_ONLY",
            options = listOf(
                LfSelectOption(
                    value = TunnelScope.ALL_EXCEPT_WI_FI_ONLY.name,
                    label = "ALL_EXCEPT_WI_FI_ONLY",
                    supporting = "Monitor Mode stores this scope value only; no tunnel or route is configured.",
                ),
                LfSelectOption(
                    value = TunnelScope.ONLY_THROUGH_VPN.name,
                    label = "ONLY_THROUGH_VPN (not available)",
                    supporting = "Unavailable in this build; selecting it reports the platform limitation.",
                ),
            ),
            onSelect = { value ->
                val scope = TunnelScope.entries.firstOrNull { it.name == value }
                if (scope != null) onSelectTunnelScope(scope)
            },
            supportingText = "Retained for Windows bundle compatibility. LocalFlow VPN Mode is not available in this build.",
        )
    }
}

@Composable
private fun LfSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, style = MaterialTheme.typography.titleSmall, color = LfPalette.MainText)
            Spacer(Modifier.height(2.dp))
            Text(text = subtitle, style = MaterialTheme.typography.bodySmall, color = LfPalette.MutedText)
        }
        Spacer(Modifier.width(10.dp))
        LfSwitch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun BundleCard(
    view: EngineView,
    busyAction: String?,
    onExport: () -> Unit,
    onImport: () -> Unit,
) {
    LfCard(modifier = Modifier.fillMaxWidth()) {
        LfSectionHeader(
            title = "Configuration bundle",
            subtitle = "LocalFlow JSON schema v1 · Windows-compatible fields · SAF file picker, no storage permission",
        )
        Spacer(Modifier.height(10.dp))
        LfBanner(
            text = "Export includes settings, IP rules, and app policies only. It never includes runtime status, logs, diagnostic history, secrets, or device identifiers. Import validates and decodes the whole bundle first, skips Windows executable app rules (path without package) with an explicit count, normalizes any requested VPN mode to Monitor Mode, and reports repairs and skips.",
            kind = LfBannerKind.INFO,
        )
        Spacer(Modifier.height(10.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            LfPrimaryButton(
                text = if (busyAction == "export") "Exporting…" else "Export configuration",
                onClick = onExport,
                enabled = busyAction == null,
                loading = busyAction == "export",
                icon = painterResource(R.drawable.ic_export),
                modifier = Modifier.weight(1f),
            )
            LfSecondaryButton(
                text = if (busyAction == "import") "Importing…" else "Import configuration",
                onClick = onImport,
                enabled = busyAction == null,
                icon = painterResource(R.drawable.ic_import),
                modifier = Modifier.weight(1f),
            )
        }
        val lastImport = view.lastImportSummary
        if (lastImport != null) {
            Spacer(Modifier.height(10.dp))
            LfDivider()
            Spacer(Modifier.height(8.dp))
            Text(
                text = "Last import in this session",
                style = MaterialTheme.typography.labelMedium,
                color = LfPalette.MutedText,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = lastImport.summaryText(),
                style = MaterialTheme.typography.bodySmall,
                color = LfPalette.MainText,
            )
            if (lastImport.warnings.isNotEmpty() || lastImport.repairs.isNotEmpty()) {
                Spacer(Modifier.height(5.dp))
                lastImport.warnings.forEach { warning ->
                    Text(
                        text = "Warning: $warning",
                        style = MaterialTheme.typography.bodySmall,
                        color = LfPalette.Warning,
                    )
                }
                lastImport.repairs.forEach { repair ->
                    Text(
                        text = "Normalized: $repair",
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = LfMonoFamily),
                        color = LfPalette.MutedText,
                    )
                }
            }
        }
    }
}

@Composable
private fun LogsCard(
    view: EngineView,
    busyAction: String?,
    onExportLogs: () -> Unit,
    onClearLogs: () -> Unit,
) {
    LfCard(modifier = Modifier.fillMaxWidth()) {
        LfSectionHeader(
            title = "Local logs",
            subtitle = "${view.logs.size} buffered entries · rotating file 2 MiB with one backup · no secrets, SSIDs, BSSIDs, MACs, or location",
            trailing = {
                if (view.logs.isNotEmpty()) {
                    LfTextButton(text = "Clear", onClick = onClearLogs, color = LfPalette.Danger)
                }
            },
        )
        Spacer(Modifier.height(10.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            LfSecondaryButton(
                text = if (busyAction == "logs") "Exporting…" else "Export logs",
                onClick = onExportLogs,
                enabled = busyAction == null,
                icon = painterResource(R.drawable.ic_export),
            )
            LfSecondaryButton(
                text = "Clear logs",
                onClick = onClearLogs,
                enabled = view.logs.isNotEmpty(),
                icon = painterResource(R.drawable.ic_delete),
            )
        }
        Spacer(Modifier.height(10.dp))
        if (view.logs.isEmpty()) {
            LfEmptyState(
                title = "No log entries",
                message = "Network changes, configuration actions, diagnostics, and alert attempts are recorded here according to the configured log level.",
            )
        } else {
            val visible = view.logs.asReversed().take(80)
            Text(
                text = if (view.logs.size > visible.size) {
                    "Showing newest ${visible.size} of ${view.logs.size} entries"
                } else {
                    "Newest first · ${visible.size} entries"
                },
                style = MaterialTheme.typography.labelSmall,
                color = LfPalette.FaintText,
            )
            Spacer(Modifier.height(4.dp))
            visible.forEach { entry ->
                LogRow(entry)
                LfDivider()
            }
        }
    }
}

@Composable
private fun LogRow(entry: LogEntry) {
    val color = when (entry.severity) {
        LogSeverity.DEBUG -> LfPalette.FaintText
        LogSeverity.INFO -> LfPalette.Cyan
        LogSeverity.WARN -> LfPalette.Warning
        LogSeverity.ERROR -> LfPalette.Danger
    }
    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = entry.severity.wire.uppercase(),
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                color = color,
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = TimeFormatter.formatDateTime(entry.timestampEpochMs),
                style = MaterialTheme.typography.labelSmall,
                color = LfPalette.FaintText,
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = entry.component,
                style = MaterialTheme.typography.labelSmall,
                color = LfPalette.MutedText,
            )
        }
        Spacer(Modifier.height(2.dp))
        Text(
            text = entry.event,
            style = MaterialTheme.typography.bodySmall,
            color = LfPalette.MainText,
        )
        entry.errorDetail?.let { detail ->
            Spacer(Modifier.height(2.dp))
            Text(
                text = detail,
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = LfMonoFamily),
                color = LfPalette.MutedText,
            )
        }
    }
}

@Composable
private fun AboutCard(appVersion: String) {
    LfCard(modifier = Modifier.fillMaxWidth()) {
        LfSectionHeader(
            title = "About LocalFlow",
            subtitle = "VPN-Independent Local Network Manager · native Android",
        )
        Spacer(Modifier.height(8.dp))
        LfInfoRow("Version", "$appVersion (versionCode 1)")
        LfInfoRow("Package", "com.localflow.android", monospace = true)
        LfInfoRow("Mode", "Monitor Mode only · no VpnService, no VPN consent, no route changes")
        LfInfoRow("Data", "All configuration, logs, and diagnostic history stay on this device")
        LfInfoRow("Telemetry", "None — no analytics, crash reporting, ads, or cloud sync")
        Spacer(Modifier.height(8.dp))
        Text(
            text = "Permissions requested",
            style = MaterialTheme.typography.titleSmall,
            color = LfPalette.MainText,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = "• INTERNET — outbound TCP diagnostics you start and UDP observation sends\n" +
                "• ACCESS_NETWORK_STATE — ConnectivityManager network and VPN transport observation\n" +
                "• POST_NOTIFICATIONS — optional local failure alerts (Android 13+)\n\n" +
                "Not requested: QUERY_ALL_PACKAGES, BIND_VPN_SERVICE, location, storage, contacts, or accessibility. File import/export uses the system Storage Access Framework picker.",
            style = MaterialTheme.typography.bodySmall,
            color = LfPalette.MutedText,
        )
        Spacer(Modifier.height(8.dp))
        LfBanner(
            text = "Ordinary Android apps cannot override another VPN's routes, force apps outside a third-party VPN, or inspect its split-tunnel configuration. LocalFlow reports these limits instead of faking enforcement.",
            kind = LfBannerKind.INFO,
        )
    }
}

@Composable
private fun ImportSummaryDialog(summary: ImportSummary, onDismiss: () -> Unit) {
    LfDialog(
        title = "Import complete",
        subtitle = "Existing rules and settings were replaced after validation.",
        onDismiss = onDismiss,
        confirmLabel = "Done",
        dismissLabel = null,
        onConfirm = onDismiss,
        content = {
            Text(
                text = summary.summaryText(),
                style = MaterialTheme.typography.bodyMedium,
                color = LfPalette.MainText,
            )
            Spacer(Modifier.height(8.dp))
            summary.warnings.forEach { warning ->
                LfBanner(text = warning, kind = LfBannerKind.WARNING)
                Spacer(Modifier.height(6.dp))
            }
            if (summary.repairs.isNotEmpty()) {
                Text(
                    text = "Normalized values",
                    style = MaterialTheme.typography.labelMedium,
                    color = LfPalette.MutedText,
                )
                Spacer(Modifier.height(4.dp))
                summary.repairs.forEach { repair ->
                    Text(
                        text = "• $repair",
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = LfMonoFamily),
                        color = LfPalette.MutedText,
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            LfBanner(
                text = "Operating mode is always normalized to Monitor Mode. Imported rules are saved as configuration; no route is applied or verified by importing.",
                kind = LfBannerKind.INFO,
            )
        },
    )
}

@Composable
private fun ClearLogsDialog(
    onDismiss: () -> Unit,
    onConfirm: suspend () -> EngineResult<Unit>,
    onCleared: () -> Unit,
) {
    var clearing by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    LfDialog(
        title = "Clear local logs?",
        subtitle = "Both the active log file and the rotated backup are deleted.",
        onDismiss = { if (!clearing) onDismiss() },
        confirmLabel = if (clearing) "Clearing…" else "Clear logs",
        destructive = true,
        confirmEnabled = !clearing,
        onConfirm = {
            if (!clearing) {
                clearing = true
                error = null
                scope.launch {
                    when (val result = onConfirm()) {
                        is EngineResult.Success -> {
                            clearing = false
                            onCleared()
                        }
                        is EngineResult.Failure -> {
                            clearing = false
                            error = result.error.userMessage
                        }
                    }
                }
            }
        },
        content = {
            if (error != null) {
                LfBanner(text = error.orEmpty(), kind = LfBannerKind.DANGER)
                Spacer(Modifier.height(8.dp))
            }
            Text(
                text = "Diagnostic history, IP rules, app policies, and settings are not affected. A single 'logs cleared' entry is recorded afterward.",
                style = MaterialTheme.typography.bodySmall,
                color = LfPalette.MutedText,
            )
        },
    )
}
