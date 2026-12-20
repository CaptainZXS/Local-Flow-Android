package com.localflow.android.feature.apps

import androidx.compose.foundation.background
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.localflow.android.common.TimeFormatter
import com.localflow.android.designsystem.LfBadge
import com.localflow.android.designsystem.LfCard
import com.localflow.android.designsystem.LfEmptyState
import com.localflow.android.designsystem.LfIconButton
import com.localflow.android.designsystem.LfInfoRow
import com.localflow.android.designsystem.LfMonoFamily
import com.localflow.android.designsystem.LfPalette
import com.localflow.android.designsystem.R
import com.localflow.android.model.AppRuleView
import com.localflow.android.model.PackageState
import com.localflow.android.model.PolicyConflictSeverity
import com.localflow.android.model.StatusClassifier
import com.localflow.android.model.VpnOwnerCategory

/**
 * Per-application policy details. Deliberately separates:
 * - Configuration: what the user saved.
 * - Enforcement: what Android or an authorized VPN engine actually applied.
 * - Verification: what LocalFlow actually measured (its own sockets only).
 */
@Composable
fun AppPolicyDetailsScreen(
    ruleId: String,
    onBack: () -> Unit,
    viewModel: AppsViewModel = hiltViewModel(),
) {
    val view by viewModel.view.collectAsStateWithLifecycle()
    val ruleView: AppRuleView? = view.appRuleViews.firstOrNull { it.rule.id == ruleId }
    Box(modifier = Modifier.fillMaxSize().background(LfPalette.Background)) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                LfIconButton(
                    icon = painterResource(R.drawable.ic_arrow_back),
                    contentDescription = "Back to App Selection",
                    onClick = onBack,
                )
                Spacer(Modifier.width(12.dp))
                Column {
                    Text("Policy details", style = MaterialTheme.typography.headlineSmall, color = LfPalette.MainText)
                    Text(
                        "Configuration, enforcement and verification are reported separately.",
                        style = MaterialTheme.typography.bodySmall,
                        color = LfPalette.MutedText,
                    )
                }
            }
            if (ruleView == null) {
                LfCard(modifier = Modifier.fillMaxWidth()) {
                    LfEmptyState(
                        title = "Policy not found",
                        message = "This policy may have been deleted. Go back to App Selection and refresh.",
                        actionLabel = "Back",
                        onAction = onBack,
                    )
                }
                return@Column
            }
            val rule = ruleView.rule
            val evaluation = ruleView.evaluation
            val combination = evaluation.combination
            LfCard(modifier = Modifier.fillMaxWidth()) {
                Text(rule.name, style = MaterialTheme.typography.titleLarge, color = LfPalette.MainText)
                Spacer(Modifier.height(2.dp))
                Text(
                    text = rule.packageName,
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = LfMonoFamily),
                    color = LfPalette.MutedText,
                )
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    LfBadge(rule.networkPolicy.badge, networkPolicyColor(rule.networkPolicy))
                    Spacer(Modifier.width(5.dp))
                    LfBadge(rule.vpnPolicy.badge, vpnPolicyColor(rule.vpnPolicy))
                    Spacer(Modifier.width(5.dp))
                    LfBadge(
                        combination.result.badge,
                        executionColor(combination.result),
                    )
                }
            }

            LfCard(modifier = Modifier.fillMaxWidth()) {
                SectionTitle("Configuration", "What you requested. Saved locally in Room.")
                LfInfoRow("Network connection", rule.networkPolicy.displayName)
                LfInfoRow("VPN routing", rule.vpnPolicy.displayName)
                LfInfoRow("Enabled", if (rule.enabled) "Yes" else "No")
                LfInfoRow("Description", rule.description.ifBlank { "None" })
                LfInfoRow("Created", TimeFormatter.formatDateTime(rule.createdAtEpochMs))
                LfInfoRow("Updated", TimeFormatter.formatDateTime(rule.updatedAtEpochMs))
                LfInfoRow(
                    "Approved baseline",
                    rule.baseline?.let { "${it.versionName ?: "?"} (${it.versionCode})" } ?: "None recorded",
                )
            }

            LfCard(modifier = Modifier.fillMaxWidth()) {
                SectionTitle("Runtime observation", "Live state. Never persisted as part of the policy.")
                val defaultNetwork = view.network.defaultNetwork
                LfInfoRow(
                    "Default network",
                    defaultNetwork?.let { "${it.label} · ${it.interfaceLabel}" } ?: "No default network observed",
                )
                LfInfoRow(
                    "Wi-Fi available",
                    if (!view.network.isObserved) {
                        "Not observed"
                    } else if (view.network.nonVpnNetworks.any { it.transports.contains(com.localflow.android.model.NetworkTransport.WIFI) }) {
                        "Yes"
                    } else {
                        "No"
                    },
                )
                LfInfoRow(
                    "Cellular available",
                    if (!view.network.isObserved) {
                        "Not observed"
                    } else if (view.network.nonVpnNetworks.any { it.transports.contains(com.localflow.android.model.NetworkTransport.CELLULAR) }) {
                        "Yes"
                    } else {
                        "No"
                    },
                )
                LfInfoRow(
                    "Internet validated (default)",
                    when {
                        defaultNetwork == null -> "No default network"
                        defaultNetwork.capabilities.validated -> "Yes"
                        defaultNetwork.capabilities.internet -> "Internet capability, not validated"
                        else -> "No"
                    },
                )
                LfInfoRow(
                    "Metered (default)",
                    defaultNetwork?.let { if (it.capabilities.notMetered) "No (unmetered)" else "Yes" } ?: "Unknown",
                )
                LfInfoRow(
                    "VPN detection",
                    when (view.vpn.owner) {
                        VpnOwnerCategory.NONE -> "No VPN transport observed (not proof that none is installed)"
                        VpnOwnerCategory.LOCALFLOW -> "LocalFlow VPN active"
                        VpnOwnerCategory.THIRD_PARTY_OR_UNKNOWN -> "VPN transport observed · provider not exposed to LocalFlow"
                    },
                )
                LfInfoRow(
                    "LocalFlow VPN session",
                    "${view.vpnRuntime.sessionLabel} · ${view.vpnRuntime.upstreamLabel}",
                )
                LfInfoRow(
                    "Active interface plan",
                    view.vpnRuntime.planLabel,
                )
                LfInfoRow("Package state", ruleView.evaluation.packageState.label)
            }

            LfCard(modifier = Modifier.fillMaxWidth()) {
                SectionTitle("Enforcement capability", "What Android or an authorized VPN engine can actually apply.")
                LfInfoRow("Verdict", combination.result.label, valueColor = executionColor(combination.result))
                Text(
                    text = combination.reason,
                    style = MaterialTheme.typography.bodySmall,
                    color = LfPalette.MutedText,
                )
                Spacer(Modifier.height(6.dp))
                LfInfoRow("Network dimension", combination.network.result.label)
                Text(combination.network.reason, style = MaterialTheme.typography.bodySmall, color = LfPalette.MutedText)
                Spacer(Modifier.height(6.dp))
                LfInfoRow("VPN dimension", combination.vpn.result.label)
                Text(combination.vpn.reason, style = MaterialTheme.typography.bodySmall, color = LfPalette.MutedText)
                Spacer(Modifier.height(6.dp))
                LfInfoRow("Capability", combination.enforcementCapability)
                if (combination.conflicts.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    Text("Conflicts and limits", style = MaterialTheme.typography.titleSmall, color = LfPalette.MainText)
                    combination.conflicts.forEach { conflict ->
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "• ${conflict.message}",
                            style = MaterialTheme.typography.bodySmall,
                            color = if (conflict.severity == PolicyConflictSeverity.WARNING) LfPalette.Warning else LfPalette.MutedText,
                        )
                    }
                }
            }

            LfCard(modifier = Modifier.fillMaxWidth()) {
                SectionTitle("Verification", "What LocalFlow actually measured.")
                Text(
                    text = combination.verification,
                    style = MaterialTheme.typography.bodySmall,
                    color = LfPalette.MutedText,
                )
                Spacer(Modifier.height(6.dp))
                LfInfoRow(
                    "Latest LocalFlow diagnostic",
                    StatusClassifier.diagnosticSummary(view.latestDiagnostic)
                        ?: "No diagnostic run yet. LocalFlow tests its own sockets, not this app's traffic.",
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "A successful LocalFlow diagnostic proves only that LocalFlow's socket reached the destination on the selected network. It is not evidence of this application's route. When LocalFlow VPN is established, ENFORCED / ROUTE_APPLIED means Android applied the interface application list for this package; LocalFlow does not capture or inspect this application's packets.",
                    style = MaterialTheme.typography.bodySmall,
                    color = LfPalette.FaintText,
                )
            }

            if (ruleView.evaluation.packageState != PackageState.OK) {
                LfCard(modifier = Modifier.fillMaxWidth()) {
                    SectionTitle("Package review", "The managed application changed or is unavailable.")
                    Text(
                        text = ruleView.evaluation.inspection.message,
                        style = MaterialTheme.typography.bodySmall,
                        color = LfPalette.Warning,
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}

@Composable
private fun SectionTitle(title: String, caption: String) {
    Text(title, style = MaterialTheme.typography.titleMedium, color = LfPalette.MainText)
    Spacer(Modifier.height(2.dp))
    Text(caption, style = MaterialTheme.typography.bodySmall, color = LfPalette.FaintText)
    Spacer(Modifier.height(6.dp))
}
