package com.localflow.android.feature.dashboard

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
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
import com.localflow.android.designsystem.LfPrimaryButton
import com.localflow.android.designsystem.LfScreenHeader
import com.localflow.android.designsystem.LfSecondaryButton
import com.localflow.android.designsystem.LfSectionHeader
import com.localflow.android.designsystem.LfSelectableRow
import com.localflow.android.designsystem.LfTextButton
import com.localflow.android.designsystem.R
import com.localflow.android.model.EngineView
import com.localflow.android.model.PathProbeResult
import com.localflow.android.model.ServerConnectivityOutcome
import com.localflow.android.model.ServerConnectivityReport

@Composable
fun DashboardScreen(
    viewModel: DashboardViewModel = hiltViewModel(),
    onOpenRules: () -> Unit = {},
    onAddIpRule: () -> Unit = {},
    onOpenApps: () -> Unit = {},
    onOpenNetwork: () -> Unit = {},
    onOpenVpn: () -> Unit = {},
    onOpenDiagnostics: () -> Unit = {},
    onOpenSettings: () -> Unit = {},
    onOpenSetup: (Int) -> Unit = {},
) {
    val view by viewModel.view.collectAsStateWithLifecycle()
    val test by viewModel.test.collectAsStateWithLifecycle()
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
                title = "Dashboard",
                subtitle = "Your local network at a glance · Monitor Mode",
                actions = {
                    LfIconButton(
                        icon = painterResource(R.drawable.ic_refresh),
                        contentDescription = "Refresh dashboard",
                        onClick = viewModel::refresh,
                        enabled = !view.isRefreshing,
                    )
                },
            )
            view.engineError?.let { error ->
                LfBanner(text = error, kind = LfBannerKind.WARNING, title = "Engine notice")
            }
            ConnectionOverviewCard(
                view = view,
                onOpenNetwork = onOpenNetwork,
                onOpenVpn = onOpenVpn,
            )
            MyServerCard(
                view = view,
                test = test,
                onTest = viewModel::testConnection,
                onCancel = viewModel::cancelTest,
                onDismissTest = viewModel::dismissTest,
                onOpenSetup = onOpenSetup,
                onOpenApps = onOpenApps,
            )
            if (test.isVisible) {
                ConnectionTestCard(test = test, onCancel = viewModel::cancelTest, onDismiss = viewModel::dismissTest)
            }
            NetworkStatusCard(view = view, onOpenNetwork = onOpenNetwork)
            QuickActionsCard(
                view = view,
                test = test,
                onTest = viewModel::testConnection,
                onOpenRules = onOpenRules,
                onAddIpRule = onAddIpRule,
                onOpenApps = onOpenApps,
                onOpenNetwork = onOpenNetwork,
            )
            MoreInformationCard(
                onOpenVpn = onOpenVpn,
                onOpenDiagnostics = onOpenDiagnostics,
                onOpenSetup = onOpenSetup,
                onOpenSettings = onOpenSettings,
            )
            Text(
                text = "${view.lastUpdatedLabel} · ${view.lastNetworkChangeLabel}",
                style = MaterialTheme.typography.bodySmall,
                color = LfPalette.FaintText,
                modifier = Modifier.padding(bottom = 8.dp),
            )
        }
    }
}

@Composable
private fun ConnectionOverviewCard(view: EngineView, onOpenNetwork: () -> Unit, onOpenVpn: () -> Unit) {
    val networks = view.network.networks
    val wifi = networks.firstOrNull { it.transports.any { transport -> transport.name == "WIFI" } }
    val cellular = networks.firstOrNull { it.transports.any { transport -> transport.name == "CELLULAR" } }
    val ethernet = networks.firstOrNull { it.transports.any { transport -> transport.name == "ETHERNET" } }
    val vpn = view.vpn.vpnTransportObserved
    val default = view.network.defaultNetwork
    val internet = default?.capabilities?.internet == true
    val headline = when {
        wifi != null -> "Connected to Wi-Fi"
        ethernet != null -> "Connected to Ethernet"
        cellular != null -> "Connected to mobile data"
        default != null -> "Connected through ${default.transport.label}"
        else -> "Not connected"
    }
    val headlineColor = when {
        wifi != null || ethernet != null || cellular != null || default != null -> LfPalette.Success
        else -> LfPalette.Warning
    }
    LfCard(modifier = Modifier.fillMaxWidth(), highlighted = true) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(12.dp)
                    .clip(CircleShape)
                    .background(headlineColor),
            )
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = headline,
                    style = MaterialTheme.typography.titleLarge,
                    color = LfPalette.MainText,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = if (view.network.isObserved) {
                        "Observed from Android network callbacks"
                    } else {
                        "Waiting for Android network information"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = LfPalette.MutedText,
                )
            }
            LfBadge(
                text = if (default != null) "DEFAULT NETWORK" else "NO NETWORK",
                color = if (default != null) LfPalette.PrimaryBlue else LfPalette.Warning,
            )
        }
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OverviewStat(
                label = "Wi-Fi",
                value = if (wifi != null) "Connected" else "Off",
                color = if (wifi != null) LfPalette.Success else LfPalette.FaintText,
                modifier = Modifier.weight(1f),
            )
            OverviewStat(
                label = "VPN",
                value = if (vpn) "Detected" else "Not detected",
                color = if (vpn) LfPalette.Purple else LfPalette.FaintText,
                modifier = Modifier.weight(1f),
            )
            OverviewStat(
                label = "Internet",
                value = when {
                    default == null -> "No network"
                    internet -> "Available"
                    else -> "Not reported"
                },
                color = if (internet) LfPalette.Success else LfPalette.Warning,
                modifier = Modifier.weight(1f),
            )
        }
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            LfSecondaryButton(text = "Network details", onClick = onOpenNetwork)
            LfSecondaryButton(text = "VPN detection", onClick = onOpenVpn)
        }
        if (!view.network.isObserved || view.network.error != null) {
            Spacer(Modifier.height(8.dp))
            LfBanner(
                text = view.network.error
                    ?: "Android has not reported a network yet. Status updates automatically when a network connects.",
                kind = LfBannerKind.INFO,
            )
        }
    }
}

@Composable
private fun OverviewStat(label: String, value: String, color: Color, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(11.dp))
            .background(LfPalette.SurfaceAlt)
            .padding(horizontal = 10.dp, vertical = 8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(modifier = Modifier.size(7.dp).clip(CircleShape).background(color))
            Spacer(Modifier.width(5.dp))
            Text(
                text = label.uppercase(),
                style = MaterialTheme.typography.labelSmall,
                color = LfPalette.MutedText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.height(3.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall,
            color = LfPalette.MainText,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun MyServerCard(
    view: EngineView,
    test: DashboardTestState,
    onTest: () -> Unit,
    onCancel: () -> Unit,
    onDismissTest: () -> Unit,
    onOpenSetup: (Int) -> Unit,
    onOpenApps: () -> Unit,
) {
    val target = view.onboarding.activeServerTarget
    val report = test.report ?: view.onboarding.lastTestReport
    LfCard(modifier = Modifier.fillMaxWidth()) {
        LfSectionHeader(
            title = "My server",
            subtitle = view.onboarding.selectedAppLabel ?: "No sharing application selected",
            trailing = {
                if (target != null) {
                    LfBadge(
                        text = target.protocol.label.uppercase(),
                        color = if (target.protocol.name == "UNKNOWN") LfPalette.MutedText else LfPalette.Cyan,
                    )
                }
            },
        )
        Spacer(Modifier.height(8.dp))
        if (target == null) {
            LfEmptyState(
                title = "No server configured",
                message = "Tell LocalFlow which app you share from and where its server listens. You can change this at any time.",
                actionLabel = "Set up server",
                onAction = { onOpenSetup(SERVER_STEP) },
            )
        } else {
            Text(
                text = target.displayLabel,
                style = MaterialTheme.typography.titleMedium,
                color = LfPalette.MainText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = target.endpointLabel,
                style = MaterialTheme.typography.bodySmall.copy(fontFamily = LfMonoFamily),
                color = LfPalette.MutedText,
            )
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(
                            when {
                                report == null -> LfPalette.FaintText
                                report.outcome == ServerConnectivityOutcome.WIFI_REACHABLE -> LfPalette.Success
                                report.anyReachable -> LfPalette.PrimaryBlue
                                else -> LfPalette.Danger
                            },
                        ),
                )
                Spacer(Modifier.width(7.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = report?.headline ?: "Not tested yet",
                        style = MaterialTheme.typography.bodySmall,
                        color = LfPalette.MainText,
                    )
                    if (report != null) {
                        Text(
                            text = report.checkedAtLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = LfPalette.FaintText,
                        )
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                LfPrimaryButton(
                    text = if (test.testing) "Testing…" else "Test connection",
                    onClick = onTest,
                    enabled = !test.testing,
                    modifier = Modifier.weight(1f),
                )
                LfSecondaryButton(
                    text = "Change",
                    onClick = { onOpenSetup(SERVER_STEP) },
                    modifier = Modifier.weight(1f),
                )
            }
            if (test.testing) {
                Spacer(Modifier.height(6.dp))
                LfTextButton(text = "Cancel test", onClick = onCancel, color = LfPalette.MutedText)
            }
            if (report != null && !test.testing) {
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    LfTextAction("View setup results", { onOpenSetup(RESULT_STEP) })
                    LfTextAction("Manage apps", onOpenApps)
                    if (test.report != null) LfTextAction("Dismiss", onDismissTest)
                }
            }
        }
    }
}

@Composable
private fun LfTextAction(text: String, onClick: () -> Unit) {
    androidx.compose.material3.TextButton(onClick = onClick, contentPadding = PaddingValues(horizontal = 4.dp)) {
        Text(text = text, style = MaterialTheme.typography.labelMedium, color = LfPalette.Cyan)
    }
}

@Composable
private fun ConnectionTestCard(test: DashboardTestState, onCancel: () -> Unit, onDismiss: () -> Unit) {
    LfCard(modifier = Modifier.fillMaxWidth()) {
        LfSectionHeader(
            title = if (test.testing) "Testing connection" else "Connection test",
            subtitle = test.progress?.phase?.label ?: test.report?.headline ?: "Result",
            trailing = {
                when {
                    test.testing -> LfBadge(text = "RUNNING", color = LfPalette.Cyan)
                    test.report != null -> LfBadge(
                        text = test.report.outcome.wire,
                        color = dashboardOutcomeColor(test.report.outcome),
                    )
                    else -> LfBadge(text = "FAILED", color = LfPalette.Danger)
                }
            },
        )
        Spacer(Modifier.height(8.dp))
        test.progress?.detail?.let { detail ->
            Text(detail, style = MaterialTheme.typography.bodySmall, color = LfPalette.MutedText)
            Spacer(Modifier.height(4.dp))
        }
        test.paths.forEach { path -> DashboardPathRow(path) }
        test.report?.let { report ->
            Spacer(Modifier.height(6.dp))
            Text(
                text = report.explanation,
                style = MaterialTheme.typography.bodySmall,
                color = LfPalette.MutedText,
            )
        }
        test.error?.let { error ->
            Spacer(Modifier.height(6.dp))
            LfBanner(text = error, kind = LfBannerKind.DANGER)
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (test.testing) {
                LfSecondaryButton(text = "Cancel", onClick = onCancel)
            } else {
                LfSecondaryButton(text = "Dismiss", onClick = onDismiss)
            }
        }
    }
}

@Composable
private fun DashboardPathRow(path: PathProbeResult) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(7.dp)
                .clip(CircleShape)
                .background(
                    when {
                        path.success -> LfPalette.Success
                        !path.attempted -> LfPalette.FaintText
                        else -> LfPalette.Danger
                    },
                ),
        )
        Spacer(Modifier.width(7.dp))
        Text(
            text = path.label,
            style = MaterialTheme.typography.bodySmall,
            color = LfPalette.MainText,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = path.durationMs?.let { "${path.statusText} · $it ms" } ?: path.statusText,
            style = MaterialTheme.typography.labelSmall,
            color = LfPalette.MutedText,
        )
    }
}

@Composable
private fun NetworkStatusCard(view: EngineView, onOpenNetwork: () -> Unit) {
    LfCard(modifier = Modifier.fillMaxWidth()) {
        LfSectionHeader(
            title = "Network status",
            subtitle = "Live Android observation",
            trailing = {
                LfTextButton(text = "Details", onClick = onOpenNetwork)
            },
        )
        Spacer(Modifier.height(4.dp))
        LfInfoRow("Wi-Fi", if (view.network.networks.any { network -> network.transports.any { it.name == "WIFI" } }) "Connected" else "Not connected")
        LfInfoRow(
            "VPN",
            if (view.vpn.vpnTransportObserved) "Detected" else "Not detected",
            valueColor = if (view.vpn.vpnTransportObserved) LfPalette.Purple else LfPalette.MainText,
        )
        LfInfoRow("Local IP", view.network.primaryPhysicalNetwork?.primaryIpv4 ?: "Not reported", monospace = true)
        LfInfoRow("Last change", view.lastNetworkChangeLabel)
    }
}

@Composable
private fun QuickActionsCard(
    view: EngineView,
    test: DashboardTestState,
    onTest: () -> Unit,
    onOpenRules: () -> Unit,
    onAddIpRule: () -> Unit,
    onOpenApps: () -> Unit,
    onOpenNetwork: () -> Unit,
) {
    val hasServer = view.onboarding.activeServerTarget != null
    LfCard(modifier = Modifier.fillMaxWidth()) {
        LfSectionHeader(title = "Quick actions", subtitle = "The tools you use most")
        Spacer(Modifier.height(10.dp))
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            LfPrimaryButton(
                text = "Test Connection",
                onClick = onTest,
                enabled = hasServer && !test.testing,
            )
            LfSecondaryButton(text = "Manage Apps", onClick = onOpenApps)
            LfSecondaryButton(text = "IP Rules", onClick = onOpenRules)
            LfSecondaryButton(text = "Add IP Rule", onClick = onAddIpRule)
            LfSecondaryButton(text = "Network Details", onClick = onOpenNetwork)
        }
    }
}

@Composable
private fun MoreInformationCard(
    onOpenVpn: () -> Unit,
    onOpenDiagnostics: () -> Unit,
    onOpenSetup: (Int) -> Unit,
    onOpenSettings: () -> Unit,
) {
    LfCard(modifier = Modifier.fillMaxWidth()) {
        LfSectionHeader(
            title = "More information",
            subtitle = "Technical details live on dedicated screens",
        )
        Spacer(Modifier.height(8.dp))
        LfSelectableRow(
            title = "VPN Detection",
            subtitle = "What Android exposes about the active VPN transport",
            selected = false,
            onClick = onOpenVpn,
        )
        Spacer(Modifier.height(5.dp))
        LfSelectableRow(
            title = "Diagnostics",
            subtitle = "Run a TCP test against a specific host and port",
            selected = false,
            onClick = onOpenDiagnostics,
        )
        Spacer(Modifier.height(5.dp))
        LfSelectableRow(
            title = "Setup Assistant",
            subtitle = "Rerun onboarding steps without deleting saved configuration",
            selected = false,
            onClick = { onOpenSetup(0) },
        )
        Spacer(Modifier.height(5.dp))
        LfSelectableRow(
            title = "Settings",
            subtitle = "Behavior, logs, import/export, and about",
            selected = false,
            onClick = onOpenSettings,
        )
    }
}

internal fun dashboardOutcomeColor(outcome: ServerConnectivityOutcome): Color = when (outcome) {
    ServerConnectivityOutcome.WIFI_REACHABLE -> LfPalette.Success
    ServerConnectivityOutcome.DEFAULT_NETWORK_REACHABLE -> LfPalette.PrimaryBlue
    ServerConnectivityOutcome.OTHER_NETWORK_REACHABLE -> LfPalette.Cyan
    ServerConnectivityOutcome.UNREACHABLE -> LfPalette.Danger
    ServerConnectivityOutcome.VPN_DETECTED_LOCAL_UNAVAILABLE -> LfPalette.Warning
    ServerConnectivityOutcome.INCOMPLETE -> LfPalette.MutedText
}

private const val SERVER_STEP = 4
private const val RESULT_STEP = 6
