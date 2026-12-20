package com.localflow.android.feature.onboarding

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.localflow.android.designsystem.LfBadge
import com.localflow.android.designsystem.LfBanner
import com.localflow.android.designsystem.LfBannerKind
import com.localflow.android.designsystem.LfCard
import com.localflow.android.designsystem.LfEmptyState
import com.localflow.android.designsystem.LfInfoRow
import com.localflow.android.designsystem.LfMonoFamily
import com.localflow.android.designsystem.LfPalette
import com.localflow.android.designsystem.LfPrimaryButton
import com.localflow.android.designsystem.LfSecondaryButton
import com.localflow.android.designsystem.R
import com.localflow.android.model.ConnectivityTestPhase
import com.localflow.android.model.PathProbeResult
import com.localflow.android.model.ServerConnectivityOutcome
import com.localflow.android.model.ServerConnectivityReport

@Composable
internal fun ConnectivityTestStep(state: OnboardingUiState, viewModel: OnboardingViewModel) {
    val target = state.activeTarget
    val report = state.currentReport
    StepScaffold(
        title = "Let's check if your server is reachable.",
        subtitle = if (target != null) {
            "Testing ${target.endpointLabel} with real TCP connections from this device."
        } else {
            "No server is configured yet."
        },
        footer = {
            if (state.testing) {
                LfSecondaryButton(
                    text = "Cancel test",
                    onClick = viewModel::cancelTest,
                    modifier = Modifier.fillMaxWidth(),
                )
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    LfSecondaryButton(
                        text = "Server address",
                        onClick = { viewModel.goTo(com.localflow.android.model.OnboardingStep.SERVER_ADDRESS.index) },
                        modifier = Modifier.weight(1f),
                    )
                    LfPrimaryButton(
                        text = "View results",
                        onClick = viewModel::openResult,
                        enabled = report != null,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        },
    ) {
        if (target == null) {
            LfBanner(
                text = "Add a server address before running the connection test.",
                kind = LfBannerKind.WARNING,
            )
        } else {
            LfCard(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = target.displayLabel,
                    style = MaterialTheme.typography.titleMedium,
                    color = LfPalette.MainText,
                )
                Text(
                    text = target.endpointLabel,
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = LfMonoFamily),
                    color = LfPalette.MutedText,
                )
                state.selectedAppLabel?.let { label ->
                    Spacer(Modifier.height(4.dp))
                    LfBadge(text = label, color = LfPalette.PrimaryBlue)
                }
            }
        }
        LfCard(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = "Test progress",
                style = MaterialTheme.typography.titleSmall,
                color = LfPalette.MainText,
            )
            Spacer(Modifier.height(6.dp))
            val currentPhase = state.progress?.phase
            val finished = report != null
            ConnectivityTestPhase.entries.forEachIndexed { index, phase ->
                val isDone = finished || (currentPhase != null && index < currentPhase.ordinal)
                val isActive = !finished && currentPhase == phase && state.testing
                PhaseRow(
                    label = phase.label,
                    detail = if (isActive) state.progress?.detail else null,
                    done = isDone,
                    active = isActive,
                )
            }
            if (!state.testing && report == null && target != null) {
                Spacer(Modifier.height(6.dp))
                LfPrimaryButton(
                    text = "Start connection test",
                    onClick = viewModel::startTest,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        if (state.finishedPaths.isNotEmpty()) {
            Text(
                text = "Paths tested",
                style = MaterialTheme.typography.titleSmall,
                color = LfPalette.MainText,
            )
            state.finishedPaths.forEach { path -> PathCard(path) }
        }
        state.testError?.let { error ->
            LfBanner(text = error, kind = LfBannerKind.DANGER, title = "The test could not be completed")
        }
        report?.let { result ->
            LfBanner(
                text = result.headline,
                kind = when (result.outcome) {
                    ServerConnectivityOutcome.WIFI_REACHABLE -> LfBannerKind.SUCCESS
                    ServerConnectivityOutcome.UNREACHABLE -> LfBannerKind.DANGER
                    else -> LfBannerKind.WARNING
                },
                title = "Latest result",
                actionLabel = "Run test again",
                onAction = viewModel::retest,
            )
        }
        Text(
            text = "A successful connection only proves that LocalFlow reached this address through a particular network at this time. It does not prove which network another application uses.",
            style = MaterialTheme.typography.labelSmall,
            color = LfPalette.FaintText,
        )
    }
}

@Composable
private fun PhaseRow(label: String, detail: String?, done: Boolean, active: Boolean) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier.size(18.dp),
            contentAlignment = Alignment.Center,
        ) {
            when {
                done -> Icon(
                    painter = painterResource(R.drawable.ic_check),
                    contentDescription = null,
                    tint = LfPalette.Success,
                    modifier = Modifier.size(15.dp),
                )
                active -> CircularProgressIndicator(
                    modifier = Modifier.size(13.dp),
                    strokeWidth = 2.dp,
                    color = LfPalette.Cyan,
                )
                else -> Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(LfPalette.Border),
                )
            }
        }
        Spacer(Modifier.width(8.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodySmall,
                color = when {
                    done -> LfPalette.MainText
                    active -> LfPalette.Cyan
                    else -> LfPalette.MutedText
                },
            )
            if (!detail.isNullOrBlank()) {
                Text(
                    text = detail,
                    style = MaterialTheme.typography.labelSmall,
                    color = LfPalette.FaintText,
                )
            }
        }
    }
}

@Composable
internal fun PathCard(path: PathProbeResult) {
    LfCard(modifier = Modifier.fillMaxWidth(), padding = androidx.compose.foundation.layout.PaddingValues(13.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = path.label,
                style = MaterialTheme.typography.titleSmall,
                color = LfPalette.MainText,
                modifier = Modifier.weight(1f),
            )
            LfBadge(
                text = path.statusText.uppercase(),
                color = when {
                    path.success -> LfPalette.Success
                    !path.attempted -> LfPalette.MutedText
                    else -> LfPalette.Danger
                },
            )
        }
        Spacer(Modifier.height(5.dp))
        LfInfoRow("Bind", if (path.boundToNetwork) "Socket bound to network" else "Default socket")
        path.networkLabel?.let { LfInfoRow("Network", it) }
        path.interfaceName?.let { LfInfoRow("Interface", it, monospace = true) }
        path.resolvedAddress?.let { LfInfoRow("Resolved", it, monospace = true) }
        path.localAddress?.let { LfInfoRow("Local address", it, monospace = true) }
        path.durationMs?.let { LfInfoRow("Duration", "$it ms") }
        path.errorMessage?.let { LfInfoRow("Failure", it, valueColor = LfPalette.Danger) }
        path.notes.forEach { note ->
            Spacer(Modifier.height(3.dp))
            Text(note, style = MaterialTheme.typography.labelSmall, color = LfPalette.MutedText)
        }
    }
}

@Composable
internal fun ResultStep(state: OnboardingUiState, viewModel: OnboardingViewModel) {
    val report = state.currentReport
    StepScaffold(
        title = "Connection result",
        subtitle = "What LocalFlow actually observed during the test.",
        footer = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                LfSecondaryButton(
                    text = "Test again",
                    onClick = viewModel::retest,
                    modifier = Modifier.weight(1f),
                )
                LfPrimaryButton(
                    text = "Continue",
                    onClick = viewModel::next,
                    enabled = report != null,
                    modifier = Modifier.weight(1f).testTag("setup_result_continue"),
                )
            }
        },
    ) {
        if (report == null) {
            LfCard(modifier = Modifier.fillMaxWidth()) {
                LfEmptyState(
                    title = "No test result yet",
                    message = "Run the connection test so LocalFlow can describe the actual result instead of guessing.",
                    actionLabel = "Go to connection test",
                    onAction = { viewModel.goTo(com.localflow.android.model.OnboardingStep.CONNECTIVITY_TEST.index) },
                )
            }
            return@StepScaffold
        }
        val accent = outcomeColor(report.outcome)
        LfCard(modifier = Modifier.fillMaxWidth(), highlighted = true) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(accent.copy(alpha = 0.16f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painter = painterResource(
                            if (report.outcome == ServerConnectivityOutcome.WIFI_REACHABLE ||
                                report.outcome == ServerConnectivityOutcome.DEFAULT_NETWORK_REACHABLE ||
                                report.outcome == ServerConnectivityOutcome.OTHER_NETWORK_REACHABLE
                            ) {
                                R.drawable.ic_check
                            } else {
                                R.drawable.ic_warning
                            },
                        ),
                        contentDescription = null,
                        tint = accent,
                        modifier = Modifier.size(20.dp),
                    )
                }
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = report.headline,
                        style = MaterialTheme.typography.titleMedium,
                        color = LfPalette.MainText,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Spacer(Modifier.height(2.dp))
                    LfBadge(text = report.outcome.wire, color = accent)
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(
                text = report.explanation,
                style = MaterialTheme.typography.bodySmall,
                color = LfPalette.MutedText,
            )
        }
        LfCard(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = "Test details",
                style = MaterialTheme.typography.titleSmall,
                color = LfPalette.MainText,
            )
            Spacer(Modifier.height(5.dp))
            LfInfoRow("Destination", report.endpointLabel, monospace = true)
            LfInfoRow("Address type", report.hostKind.name)
            if (report.resolvedAddresses.isNotEmpty()) {
                LfInfoRow("Resolved", report.resolvedAddresses.joinToString(", "), monospace = true)
            }
            LfInfoRow("Default network", report.defaultNetworkLabel)
            LfInfoRow("Is default VPN?", if (report.defaultNetworkIsVpn) "Yes" else "No")
            LfInfoRow("VPN observed", if (report.vpnObserved) "Yes" else "No")
            LfInfoRow("Wi-Fi connected", if (report.wifiConnected) "Yes" else "No")
            report.durationMs?.let { LfInfoRow("Total duration", "$it ms") }
            LfInfoRow("Checked", report.checkedAtLabel)
        }
        Text(
            text = "Paths",
            style = MaterialTheme.typography.titleSmall,
            color = LfPalette.MainText,
        )
        report.allPaths.forEach { path -> PathCard(path) }
        if (report.troubleshooting.isNotEmpty()) {
            LfCard(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = "Troubleshooting",
                    style = MaterialTheme.typography.titleSmall,
                    color = LfPalette.MainText,
                )
                Spacer(Modifier.height(4.dp))
                report.troubleshooting.forEach { line -> BulletLine(line) }
            }
        }
        report.warnings.forEach { warning ->
            LfBanner(text = warning, kind = LfBannerKind.INFO, title = "What this result does not prove")
        }
    }
}

@Composable
internal fun FinishStep(state: OnboardingUiState, onExit: () -> Unit, viewModel: OnboardingViewModel) {
    val report = state.currentReport
    val target = state.activeTarget
    val default = state.view.network.defaultNetwork
    StepScaffold(
        title = "You're ready to use LocalFlow.",
        subtitle = "Your setup is saved on this device. You can reopen any step later from Settings → Setup Assistant.",
        footer = {
            if (report != null) {
                LfSecondaryButton(
                    text = "Review test result",
                    onClick = { viewModel.goTo(com.localflow.android.model.OnboardingStep.RESULT.index) },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            LfPrimaryButton(
                text = "Open Dashboard",
                onClick = { viewModel.finish(onDone = onExit) },
                modifier = Modifier.fillMaxWidth().testTag("setup_finish"),
            )
        },
    ) {
        LfCard(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = "Setup summary",
                style = MaterialTheme.typography.titleSmall,
                color = LfPalette.MainText,
            )
            Spacer(Modifier.height(6.dp))
            LfInfoRow("VPN status", state.detectionStatus.label)
            LfInfoRow("Your VPN choice", state.vpnChoice?.title ?: "Not selected")
            LfInfoRow("Active network", default?.label ?: "No default network")
            LfInfoRow("Sharing app", state.selectedAppLabel ?: "Not selected")
            LfInfoRow("Server", target?.endpointLabel ?: "Not configured", monospace = target != null)
            LfInfoRow("Last test", report?.headline ?: "Not tested")
        }
        if (target != null) {
            LfCard(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = "Next steps",
                    style = MaterialTheme.typography.titleSmall,
                    color = LfPalette.MainText,
                )
                Spacer(Modifier.height(4.dp))
                BulletLine("The Dashboard shows your server and its last real test result.")
                BulletLine("Use Test Connection whenever the server or network changes.")
                BulletLine("Setup Assistant in Settings lets you change VPN, app, or server selections without deleting your rules.")
            }
        }
        LfBanner(
            text = "Monitor Mode is the default and starts no VPN service. LocalFlow VPN Mode (WireGuard) starts only after you import a profile, press Connect, and approve Android's VPN consent dialog; it never changes another VPN's routing. Per-app Wi-Fi/cellular pinning remains unsupported.",
            kind = LfBannerKind.INFO,
            title = "Remember",
        )
    }
}

internal fun outcomeColor(outcome: ServerConnectivityOutcome): Color = when (outcome) {
    ServerConnectivityOutcome.WIFI_REACHABLE -> LfPalette.Success
    ServerConnectivityOutcome.DEFAULT_NETWORK_REACHABLE -> LfPalette.PrimaryBlue
    ServerConnectivityOutcome.OTHER_NETWORK_REACHABLE -> LfPalette.Cyan
    ServerConnectivityOutcome.UNREACHABLE -> LfPalette.Danger
    ServerConnectivityOutcome.VPN_DETECTED_LOCAL_UNAVAILABLE -> LfPalette.Warning
    ServerConnectivityOutcome.INCOMPLETE -> LfPalette.MutedText
}
