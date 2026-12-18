package com.localflow.android.feature.diagnostics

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
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.text.input.KeyboardType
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
import com.localflow.android.designsystem.LfEmptyState
import com.localflow.android.designsystem.LfFilterChip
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
import com.localflow.android.designsystem.LfSwitch
import com.localflow.android.designsystem.LfTextButton
import com.localflow.android.designsystem.LfTextField
import com.localflow.android.designsystem.OutcomeBadge
import com.localflow.android.designsystem.R
import com.localflow.android.designsystem.outcomeColor
import com.localflow.android.model.DiagnosticPathKind
import com.localflow.android.model.DiagnosticReport
import com.localflow.android.model.EngineView
import com.localflow.android.model.FailureKind
import com.localflow.android.model.TcpProbeResult
import kotlinx.coroutines.launch

@Composable
fun DiagnosticsScreen(viewModel: DiagnosticsViewModel = hiltViewModel()) {
    val view by viewModel.view.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()
    val destination by viewModel.destination.collectAsStateWithLifecycle()
    val portText by viewModel.portText.collectAsStateWithLifecycle()
    val ruleId by viewModel.ruleId.collectAsStateWithLifecycle()
    val selectedNetworkKey by viewModel.selectedNetworkKey.collectAsStateWithLifecycle()
    val timeoutMs by viewModel.timeoutMs.collectAsStateWithLifecycle()
    val udpEnabled by viewModel.udpEnabled.collectAsStateWithLifecycle()
    val destinationError by viewModel.destinationError.collectAsStateWithLifecycle()
    val portError by viewModel.portError.collectAsStateWithLifecycle()
    val isRunning by viewModel.isRunning.collectAsStateWithLifecycle()
    val selectedReport by viewModel.selectedReport.collectAsStateWithLifecycle()
    LfMessageEffect(message, viewModel::consumeMessage)

    var clearDialogOpen by rememberSaveable { mutableStateOf(false) }
    val networks = view.network.networks
    val selectedNetwork = selectedNetworkKey?.let { key -> networks.firstOrNull { it.runtimeKey == key } }
    val displayReport = selectedReport ?: view.latestDiagnostic

    Box(modifier = Modifier.fillMaxSize().background(LfPalette.Background)) {
        if (view.isLoading) {
            LfLoadingState(modifier = Modifier.align(Alignment.Center), label = "Preparing diagnostics…")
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
                title = "Diagnostics",
                subtitle = "Real TCP probes with literal IPv4 · no DNS lookups or ICMP",
            )
            LfBanner(
                text = "A TCP test uses a fresh socket. Selecting a network binds the socket with Android Network.bindSocket() before connecting, so the probe follows that network instead of the active VPN or default route. Results describe only this socket on this path at this time.",
                kind = LfBannerKind.INFO,
                title = "How the test works",
            )
            TestConfigurationCard(
                view = view,
                destination = destination,
                onDestinationChange = viewModel::updateDestination,
                destinationError = destinationError,
                portText = portText,
                onPortChange = viewModel::updatePort,
                portError = portError,
                selectedNetworkKey = selectedNetworkKey,
                onSelectNetwork = viewModel::selectNetwork,
                timeoutMs = timeoutMs,
                onSelectTimeout = viewModel::setTimeoutMs,
                udpEnabled = udpEnabled,
                onUdpChange = viewModel::setUdpEnabled,
                ruleId = ruleId,
                onPrefillRule = viewModel::prefillFromRule,
                onClearPrefill = viewModel::clearPrefill,
                isRunning = isRunning,
                onRun = viewModel::runDiagnostic,
                onCancel = viewModel::cancelDiagnostic,
            )
            if (isRunning) {
                LfCard(modifier = Modifier.fillMaxWidth()) {
                    LfLoadingState(
                        label = "Running ${if (portText.isBlank()) "observation" else "TCP connection"} to $destination…",
                    )
                    Text(
                        text = if (selectedNetworkKey == null) {
                            "Using the unbound system default path."
                        } else {
                            "Socket bound to ${selectedNetwork?.selectorLabel ?: "the selected network"}."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = LfPalette.MutedText,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
            CurrentReportCard(
                report = displayReport,
                onRefresh = viewModel::refresh,
            )
            HistoryCard(
                view = view,
                selectedReport = displayReport,
                onSelectReport = viewModel::selectReport,
                onClearHistory = { clearDialogOpen = true },
            )
            Text(
                text = DiagnosticReport.FOOTER_NOTE,
                style = MaterialTheme.typography.bodySmall,
                color = LfPalette.FaintText,
                modifier = Modifier.padding(bottom = 10.dp),
            )
        }
    }

    if (clearDialogOpen) {
        ClearHistoryDialog(
            onDismiss = { clearDialogOpen = false },
            onConfirm = { viewModel.clearHistory() },
            onCleared = { clearDialogOpen = false },
        )
    }
}

@Composable
private fun TestConfigurationCard(
    view: EngineView,
    destination: String,
    onDestinationChange: (String) -> Unit,
    destinationError: String?,
    portText: String,
    onPortChange: (String) -> Unit,
    portError: String?,
    selectedNetworkKey: String?,
    onSelectNetwork: (String?) -> Unit,
    timeoutMs: Int,
    onSelectTimeout: (Int) -> Unit,
    udpEnabled: Boolean,
    onUdpChange: (Boolean) -> Unit,
    ruleId: String?,
    onPrefillRule: (com.localflow.android.model.IpRule) -> Unit,
    onClearPrefill: () -> Unit,
    isRunning: Boolean,
    onRun: () -> Unit,
    onCancel: () -> Unit,
) {
    val networks = view.network.networks
    val selectedNetwork = selectedNetworkKey?.let { key -> networks.firstOrNull { it.runtimeKey == key } }
    LfCard(modifier = Modifier.fillMaxWidth()) {
        LfSectionHeader(
            title = "Test destination and path",
            subtitle = "Literal IPv4 address only. Leave the port blank to store a CONFIGURED observation without testing a service.",
        )
        Spacer(Modifier.height(10.dp))
        if (view.ipRuleViews.isNotEmpty()) {
            Text(
                text = "Start from a saved IP rule",
                style = MaterialTheme.typography.labelMedium,
                color = LfPalette.MutedText,
            )
            Spacer(Modifier.height(5.dp))
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                view.ipRuleViews.forEach { ruleView ->
                    val rule = ruleView.rule
                    LfFilterChip(
                        text = "${rule.name} · ${rule.ip}${rule.port?.let { ":$it" }.orEmpty()}",
                        selected = ruleId == rule.id,
                        onClick = {
                            if (ruleId == rule.id) onClearPrefill() else onPrefillRule(rule)
                        },
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
        }
        LfTextField(
            value = destination,
            onValueChange = onDestinationChange,
            label = "Destination IPv4 address",
            placeholder = "192.168.0.104",
            enabled = !isRunning,
            error = destinationError,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            leadingIcon = painterResource(R.drawable.ic_search),
        )
        Spacer(Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            LfTextField(
                value = portText,
                onValueChange = onPortChange,
                label = "TCP port (optional)",
                placeholder = "8096",
                enabled = !isRunning,
                error = portError,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.weight(0.42f),
            )
            LfSelectField(
                label = "Timeout",
                selectedLabel = "$timeoutMs ms",
                options = listOf(1000, 2000, 3000, 5000, 8000).map { ms ->
                    LfSelectOption(ms.toString(), "$ms ms (${ms / 1000} s)")
                },
                onSelect = { value -> value.toIntOrNull()?.let(onSelectTimeout) },
                enabled = !isRunning,
                modifier = Modifier.weight(0.58f),
            )
        }
        Spacer(Modifier.height(10.dp))
        LfSelectField(
            label = "Socket binding / test path",
            selectedLabel = when {
                selectedNetworkKey == null -> "System default route (unbound socket)"
                selectedNetwork != null -> "Bound to ${selectedNetwork.selectorLabel}"
                else -> "Selected network unavailable"
            },
            options = buildList {
                add(
                    LfSelectOption(
                        value = "",
                        label = "System default route (unbound socket)",
                        supporting = "Uses Android's default network. May traverse an active third-party VPN; the report states what happened.",
                    ),
                )
                networks.forEach { network ->
                    add(
                        LfSelectOption(
                            value = network.runtimeKey,
                            label = "Bound to ${network.selectorLabel}${if (network.isDefault) " · default" else ""}",
                            supporting = (network.interfaceName ?: "Interface not reported") +
                                " · " + network.transports.joinToString(" + ") { it.label } +
                                if (network.isVpn) " · VPN network" else "",
                        ),
                    )
                }
            },
            onSelect = { value -> onSelectNetwork(value.ifBlank { null }) },
            enabled = !isRunning,
            supportingText = if (networks.isEmpty()) "No networks are currently observed; only the unbound system default path can be tested." else null,
        )
        if (selectedNetworkKey != null && selectedNetwork == null) {
            Spacer(Modifier.height(8.dp))
            LfBanner(
                text = "The selected network is no longer available. Running the test will report NETWORK_UNAVAILABLE without probing, or choose the system default path.",
                kind = LfBannerKind.WARNING,
                actionLabel = "Use system default",
                onAction = { onSelectNetwork(null) },
            )
        } else if (selectedNetwork?.isVpn == true) {
            Spacer(Modifier.height(8.dp))
            LfBanner(
                text = "You selected a VPN network for a bound socket test. Android may reject or restrict binding to a VPN network; LocalFlow reports the actual socket result without guessing.",
                kind = LfBannerKind.WARNING,
            )
        }
        Spacer(Modifier.height(10.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "UDP observation probe",
                    style = MaterialTheme.typography.titleSmall,
                    color = LfPalette.MainText,
                )
                Text(
                    text = "Sends one datagram to the same IPv4:port. Accepted send is recorded as observation only and never as reachability.",
                    style = MaterialTheme.typography.bodySmall,
                    color = LfPalette.MutedText,
                )
            }
            Spacer(Modifier.width(10.dp))
            LfSwitch(checked = udpEnabled, onCheckedChange = onUdpChange, enabled = !isRunning)
        }
        if (selectedNetworkKey == null) {
            Spacer(Modifier.height(8.dp))
            Text(
                text = "System default path: the socket is not bound with Network.bindSocket(), so Android chooses the route and may send it through an active VPN. The report always records when the default network is a VPN.",
                style = MaterialTheme.typography.bodySmall,
                color = LfPalette.FaintText,
            )
        } else {
            Spacer(Modifier.height(8.dp))
            Text(
                text = "If binding to the selected network is denied, LocalFlow runs one unbound system-default control socket so the report can distinguish a local filter from a destination failure. The control may use the active VPN.",
                style = MaterialTheme.typography.bodySmall,
                color = LfPalette.FaintText,
            )
        }
        Spacer(Modifier.height(12.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LfPrimaryButton(
                text = when {
                    isRunning -> "Testing…"
                    portText.isBlank() -> "Run observation (no TCP port)"
                    else -> "Run TCP test"
                },
                onClick = onRun,
                enabled = !isRunning && destination.isNotBlank(),
                loading = isRunning,
                icon = painterResource(R.drawable.ic_play),
            )
            if (isRunning) {
                LfSecondaryButton(text = "Cancel test", onClick = onCancel)
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(
            text = "Source socket IP and timing are measured on-device. A successful connection proves only that this destination accepted LocalFlow's TCP connection on that port at that time — not that every protocol or app can communicate.",
            style = MaterialTheme.typography.bodySmall,
            color = LfPalette.FaintText,
        )
    }
}

@Composable
private fun CurrentReportCard(report: DiagnosticReport?, onRefresh: () -> Unit) {
    LfCard(modifier = Modifier.fillMaxWidth(), highlighted = report != null) {
        LfSectionHeader(
            title = "Diagnostic report",
            subtitle = if (report == null) "No result yet" else report.checkedAtLabel,
            trailing = {
                if (report != null) OutcomeBadge(report.outcome)
            },
        )
        Spacer(Modifier.height(10.dp))
        if (report == null) {
            LfEmptyState(
                title = "No test has run yet",
                message = "Enter a local IPv4 address and optional TCP port, choose the path, and run a real socket test. Results are saved to local history.",
                actionLabel = "Refresh engine state",
                onAction = onRefresh,
            )
            return@LfCard
        }
        ReportBody(report)
    }
}

@Composable
private fun ReportBody(report: DiagnosticReport) {
    Text(
        text = report.endpointLabel,
        style = MaterialTheme.typography.headlineSmall.copy(
            fontFamily = LfMonoFamily,
            fontWeight = FontWeight.SemiBold,
        ),
        color = LfPalette.MainText,
    )
    Spacer(Modifier.height(4.dp))
    Row(
        modifier = Modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        LfBadge(report.outcome.wire, outcomeColor(report.outcome))
        LfBadge(report.pathKind.label.uppercase(), LfPalette.MutedText)
        if (report.boundToSelectedNetwork) LfBadge("BOUND TO NETWORK", LfPalette.Cyan)
        if (report.vpnTransportObserved) LfBadge("VPN TRANSPORT OBSERVED", LfPalette.Purple)
    }
    Spacer(Modifier.height(8.dp))
    Text(
        text = report.diagnosis,
        style = MaterialTheme.typography.bodyMedium,
        color = LfPalette.MainText,
    )
    Spacer(Modifier.height(8.dp))
    LfInfoRow("Reachability", report.reachabilityDetail, valueColor = outcomeColor(report.outcome))
    LfInfoRow("Path", report.pathKind.label)
    LfInfoRow("Selected network", report.selectedNetworkLabel)
    report.selectedInterfaceName?.let { LfInfoRow("Selected interface", it, monospace = true) }
    report.selectedGateway?.let { LfInfoRow("Selected gateway", it, monospace = true) }
    LfInfoRow("Default network at test time", report.defaultNetworkLabel)
    LfInfoRow(
        "Default network is VPN",
        if (report.defaultNetworkIsVpn) "Yes" else "No",
        valueColor = if (report.defaultNetworkIsVpn) LfPalette.Purple else LfPalette.MainText,
    )
    LfInfoRow(
        "VPN transport observed",
        if (report.vpnTransportObserved) "Yes · owner category: ${report.vpnOwner.label}" else "No",
        valueColor = if (report.vpnTransportObserved) LfPalette.Purple else LfPalette.MainText,
    )
    LfInfoRow("Timeout", "${report.timeoutMs} ms")
    val failureKind = report.failureKind
    if (failureKind != null) {
        LfInfoRow("Failure kind", failureKind.token, valueColor = LfPalette.Danger, monospace = true)
        LfInfoRow("Failure layer", report.failureLayer.label, valueColor = LfPalette.Danger)
    }
    report.bindError?.let { error ->
        LfInfoRow("Bind / permission error", error, valueColor = LfPalette.Danger)
    }

    val tcp = report.tcp
    if (tcp != null) {
        Spacer(Modifier.height(10.dp))
        LfSectionHeader(
            title = "Primary TCP probe",
            subtitle = if (report.port == null) "No TCP port was provided" else "Fresh socket · destination ${report.endpointLabel}",
        )
        Spacer(Modifier.height(6.dp))
        TcpProbeBlock(tcp, boundLabel = report.boundToSelectedNetwork)
    } else if (report.port == null) {
        Spacer(Modifier.height(8.dp))
        LfBanner(
            text = "No TCP port was configured, so LocalFlow did not test a service. Outcome stays CONFIGURED, which is not a connectivity verification.",
            kind = LfBannerKind.INFO,
        )
    }

    if (report.pathKind == DiagnosticPathKind.NETWORK_BOUND) {
        Spacer(Modifier.height(10.dp))
        LfSectionHeader(
            title = "System default control",
            subtitle = report.controlNote ?: "Run only after a bind or permission failure",
        )
        Spacer(Modifier.height(6.dp))
        val control = report.systemDefaultControl
        if (control != null) {
            LfBanner(
                text = "This control socket was not bound to the selected network. It may have used the active VPN or another default path, so it is context only.",
                kind = LfBannerKind.WARNING,
            )
            Spacer(Modifier.height(6.dp))
            TcpProbeBlock(control, boundLabel = false)
        } else {
            Text(
                text = report.controlNote ?: "No unbound control was needed for this test.",
                style = MaterialTheme.typography.bodySmall,
                color = LfPalette.MutedText,
            )
        }
    }

    if (report.udp != null || report.udpProbeEnabled) {
        Spacer(Modifier.height(10.dp))
        LfSectionHeader(
            title = "UDP observation",
            subtitle = "Never used as reachability evidence; receipt is not proven",
        )
        Spacer(Modifier.height(6.dp))
        val udp = report.udp
        if (udp == null) {
            Text(
                text = "UDP probe was enabled but no datagram was sent (a TCP port is required to address the datagram).",
                style = MaterialTheme.typography.bodySmall,
                color = LfPalette.MutedText,
            )
        } else {
            LfInfoRow(
                "Datagram",
                if (udp.accepted) {
                    "Sent ${udp.bytesSent} bytes to ${udp.destination}:${udp.port} — send accepted, delivery not proven"
                } else {
                    "Send to ${udp.destination}:${udp.port} failed: ${udp.errorMessage ?: "socket error"}"
                },
                valueColor = if (udp.accepted) LfPalette.MainText else LfPalette.Danger,
            )
            LfInfoRow("Interpretation", "Observation only — not proof of connectivity or reachability.")
        }
    }

    report.warnings.forEach { warning ->
        Spacer(Modifier.height(8.dp))
        LfBanner(text = warning, kind = LfBannerKind.INFO)
    }
}

@Composable
private fun TcpProbeBlock(result: TcpProbeResult, boundLabel: Boolean) {
    LfInfoRow(
        "Result",
        if (result.success) "TCP connection succeeded" else "TCP connection failed",
        valueColor = if (result.success) LfPalette.Success else LfPalette.Danger,
    )
    LfInfoRow("Duration", TimeFormatter.formatDuration(result.durationMs))
    LfInfoRow("Bound to selected network", if (result.boundToSelectedNetwork) "Yes" else "No")
    LfInfoRow("Local socket", result.localAddress ?: "Not available", monospace = result.localAddress != null)
    LfInfoRow("Phase", result.phase.name)
    result.errorKind?.let { kind ->
        LfInfoRow("Error kind", kind.token, valueColor = LfPalette.Danger, monospace = true)
    }
    result.errorMessage?.let { message ->
        LfInfoRow("Error", message, valueColor = LfPalette.Danger)
    }
    result.rawDetail?.let { detail ->
        LfInfoRow("Technical detail", detail, valueColor = LfPalette.FaintText, monospace = true)
    }
    if (result.success && !boundLabel) {
        LfInfoRow("Note", "Unbound socket: the route was chosen by Android, not fixed by LocalFlow.")
    }
}

@Composable
private fun HistoryCard(
    view: EngineView,
    selectedReport: DiagnosticReport?,
    onSelectReport: (DiagnosticReport) -> Unit,
    onClearHistory: () -> Unit,
) {
    LfCard(modifier = Modifier.fillMaxWidth()) {
        LfSectionHeader(
            title = "Diagnostic history",
            subtitle = "${view.diagnosticHistory.size} of max 50 entries stored locally · newest first",
            trailing = {
                if (view.diagnosticHistory.isNotEmpty()) {
                    LfTextButton(text = "Clear history", onClick = onClearHistory, color = LfPalette.Danger)
                }
            },
        )
        Spacer(Modifier.height(8.dp))
        if (view.diagnosticHistory.isEmpty()) {
            Text(
                text = "No history yet. Completed diagnostic runs are saved locally and trimmed to the newest 50; exported configuration bundles never contain history.",
                style = MaterialTheme.typography.bodySmall,
                color = LfPalette.MutedText,
            )
        } else {
            view.diagnosticHistory.forEach { report ->
                val selected = selectedReport?.id == report.id
                LfCard(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
                    onClick = { onSelectReport(report) },
                    highlighted = selected,
                    padding = androidx.compose.foundation.layout.PaddingValues(12.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = report.endpointLabel,
                            style = MaterialTheme.typography.bodyMedium.copy(
                                fontFamily = LfMonoFamily,
                                fontWeight = FontWeight.Medium,
                            ),
                            color = LfPalette.MainText,
                            modifier = Modifier.weight(1f),
                        )
                        OutcomeBadge(report.outcome)
                    }
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = "${report.checkedAtLabel} · ${report.pathKind.label} · ${report.selectedNetworkLabel}",
                        style = MaterialTheme.typography.labelSmall,
                        color = LfPalette.MutedText,
                    )
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = report.diagnosis,
                        style = MaterialTheme.typography.bodySmall,
                        color = LfPalette.MutedText,
                        maxLines = 3,
                    )
                    val failureKind = report.failureKind
                    if (failureKind != null) {
                        Spacer(Modifier.height(3.dp))
                        Text(
                            text = "Failure: ${failureKind.token} · ${report.failureLayer.label}",
                            style = MaterialTheme.typography.labelSmall,
                            color = LfPalette.Danger,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ClearHistoryDialog(
    onDismiss: () -> Unit,
    onConfirm: suspend () -> EngineResult<Unit>,
    onCleared: () -> Unit,
) {
    var clearing by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    LfDialog(
        title = "Clear diagnostic history?",
        subtitle = "Saved IP rules and app policies are not affected.",
        onDismiss = { if (!clearing) onDismiss() },
        confirmLabel = if (clearing) "Clearing…" else "Clear history",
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
                text = "All locally saved diagnostic reports will be deleted. Configuration bundles and exported logs are not affected.",
                style = MaterialTheme.typography.bodySmall,
                color = LfPalette.MutedText,
            )
        },
    )
}

@Suppress("unused")
private fun failureKindUnused(kind: FailureKind): String = kind.token
