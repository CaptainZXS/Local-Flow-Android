package com.localflow.android.feature.apps

import android.graphics.Bitmap
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.localflow.android.common.EngineResult
import com.localflow.android.common.LocalFlowError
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
import com.localflow.android.designsystem.LfSearchField
import com.localflow.android.designsystem.LfSecondaryButton
import com.localflow.android.designsystem.LfSelectableRow
import com.localflow.android.designsystem.LfSwitch
import com.localflow.android.designsystem.LfTabs
import com.localflow.android.designsystem.LfTextButton
import com.localflow.android.designsystem.LfTextField
import com.localflow.android.designsystem.StatusBadge
import com.localflow.android.designsystem.packageStateColor
import com.localflow.android.designsystem.R
import com.localflow.android.model.AppPolicyEvaluation
import com.localflow.android.model.AppPolicyEvaluator
import com.localflow.android.model.AppPolicySelection
import com.localflow.android.model.AppRule
import com.localflow.android.model.AppRuleView
import com.localflow.android.model.InstalledApp
import com.localflow.android.model.NetworkPolicy
import com.localflow.android.model.NetworkSnapshot
import com.localflow.android.model.PackageState
import com.localflow.android.model.PolicyConflictSeverity
import com.localflow.android.model.PolicyEvaluationContext
import com.localflow.android.model.PolicyExecutionResult
import com.localflow.android.model.VpnPolicyPlan
import com.localflow.android.model.VpnRuntimeSnapshot
import com.localflow.android.model.RuleStatus
import com.localflow.android.model.VpnObservation
import com.localflow.android.model.VpnPolicy
import kotlinx.coroutines.launch

@Composable
fun AppsScreen(
    viewModel: AppsViewModel = hiltViewModel(),
    onOpenDetails: (String) -> Unit = {},
) {
    val view by viewModel.view.collectAsStateWithLifecycle()
    val icons by viewModel.icons.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()
    LfMessageEffect(message, viewModel::consumeMessage)
    val context = LocalContext.current

    var tab by rememberSaveable { mutableStateOf(0) }
    var query by rememberSaveable { mutableStateOf("") }
    var installedFilter by rememberSaveable { mutableStateOf("ALL") }
    var showSystem by rememberSaveable { mutableStateOf(false) }
    var policyFilter by rememberSaveable { mutableStateOf("ALL") }

    var dialogPackage by rememberSaveable { mutableStateOf<String?>(null) }
    var dialogRuleId by rememberSaveable { mutableStateOf<String?>(null) }
    var deleteRuleId by rememberSaveable { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    val rulesByPackage = view.appRuleViews.associateBy { it.rule.packageName }
    val installedApps = view.installedApps
    val filteredApps = installedApps.filter { app ->
        val matchesQuery = query.isBlank() ||
            app.label.contains(query.trim(), ignoreCase = true) ||
            app.packageName.contains(query.trim(), ignoreCase = true)
        val matchesSystem = showSystem || !app.isSystemApp
        val matchesManaged = installedFilter == "ALL" || rulesByPackage.containsKey(app.packageName)
        matchesQuery && matchesSystem && matchesManaged
    }
    val filteredPolicies = view.appRuleViews.filter { ruleView ->
        val rule = ruleView.rule
        val matchesQuery = query.isBlank() ||
            rule.name.contains(query.trim(), ignoreCase = true) ||
            rule.packageName.contains(query.trim(), ignoreCase = true)
        val matchesFilter = when (policyFilter) {
            "REVIEW" -> rule.enabled && ruleView.evaluation.packageState == PackageState.CHANGED
            "MISSING" -> rule.enabled && ruleView.evaluation.packageState == PackageState.MISSING
            "DISABLED" -> !rule.enabled
            "WIFI_ONLY" -> rule.networkPolicy == NetworkPolicy.WIFI_ONLY
            "MOBILE_DATA" -> rule.networkPolicy == NetworkPolicy.MOBILE_DATA_ONLY
            "THROUGH_VPN" -> rule.vpnPolicy == VpnPolicy.THROUGH_VPN
            "BYPASS_VPN" -> rule.vpnPolicy == VpnPolicy.BYPASS_VPN
            "VPN_DEFAULT" -> rule.vpnPolicy == VpnPolicy.DEFAULT
            else -> true
        }
        matchesQuery && matchesFilter
    }

    LaunchedEffect(tab, filteredApps.take(60).map { it.packageName }, filteredPolicies.map { it.rule.packageName }) {
        val packages = if (tab == 0) filteredApps.take(60).map { it.packageName } else filteredPolicies.map { it.rule.packageName }
        viewModel.ensureIcons(packages)
    }

    val dialogApp: InstalledApp? = dialogPackage?.let { pkg -> installedApps.firstOrNull { it.packageName == pkg } }
    val dialogRule: AppRule? = dialogRuleId?.let { id -> view.appRuleViews.firstOrNull { it.rule.id == id }?.rule }
    val deleteRule: AppRule? = deleteRuleId?.let { id -> view.appRuleViews.firstOrNull { it.rule.id == id }?.rule }

    Box(modifier = Modifier.fillMaxSize().background(LfPalette.Background)) {
        if (view.isLoading) {
            LfLoadingState(modifier = Modifier.align(Alignment.Center), label = "Discovering installed applications…")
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
                title = "App Selection",
                subtitle = "Discover apps and save per-app preferences · ${view.appSummary.total} managed",
                actions = {
                    LfIconButtonRefresh(onClick = viewModel::refreshCatalog)
                },
            )
            LfBanner(
                text = "Android package visibility limits discovery to launcher-visible applications; LocalFlow does not request QUERY_ALL_PACKAGES. Saved policies are enforced through LocalFlow's own WireGuard interface only when LocalFlow VPN Mode is selected and connected. Monitor Mode keeps them as configuration, and LocalFlow cannot change a third-party VPN.",
                kind = LfBannerKind.INFO,
                title = "Visibility and enforcement limits",
            )
            if (view.catalog.lastError != null) {
                LfBanner(text = view.catalog.lastError.orEmpty(), kind = LfBannerKind.DANGER)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                LfTabs(
                    tabs = listOf("Installed apps · ${installedApps.size}", "Managed policies · ${view.appSummary.total}"),
                    selectedIndex = tab,
                    onSelect = { tab = it },
                    modifier = Modifier.weight(1f),
                )
            }
            LfSearchField(
                value = query,
                onValueChange = { query = it },
                placeholder = if (tab == 0) "Search application or package" else "Search policy or package",
            )
            if (tab == 0) {
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    LfFilterChip("All apps", installedFilter == "ALL", { installedFilter = "ALL" })
                    LfFilterChip("Managed only · ${view.appSummary.total}", installedFilter == "MANAGED", { installedFilter = "MANAGED" })
                    LfFilterChip(
                        if (showSystem) "System apps shown" else "System apps hidden",
                        showSystem,
                        { showSystem = !showSystem },
                    )
                }
                if (installedApps.isEmpty()) {
                    LfCard(modifier = Modifier.fillMaxWidth()) {
                        LfEmptyState(
                            title = "No applications visible",
                            message = "Android returned no launcher-visible applications. This can happen with restricted profiles or work profiles, or while the catalog is still loading.",
                            actionLabel = "Refresh catalog",
                            onAction = viewModel::refreshCatalog,
                        )
                    }
                } else if (filteredApps.isEmpty()) {
                    LfCard(modifier = Modifier.fillMaxWidth()) {
                        LfEmptyState(
                            title = "No applications match",
                            message = "Adjust the search text, show system apps, or switch back to all applications.",
                            actionLabel = "Clear filters",
                            onAction = {
                                query = ""
                                installedFilter = "ALL"
                                showSystem = false
                            },
                        )
                    }
                } else {
                    Text(
                        text = "${filteredApps.size} of ${installedApps.size} visible apps shown" +
                            if (!showSystem) " · system apps hidden" else "",
                        style = MaterialTheme.typography.bodySmall,
                        color = LfPalette.FaintText,
                    )
                    filteredApps.forEach { app ->
                        val managed = rulesByPackage[app.packageName]
                        InstalledAppCard(
                            app = app,
                            icon = icons[app.packageName],
                            managedRule = managed?.rule,
                            status = managed?.evaluation?.status,
                            onSetPolicy = {
                                dialogPackage = app.packageName
                                dialogRuleId = managed?.rule?.id
                            },
                        )
                    }
                }
            } else {
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    LfFilterChip("All · ${view.appSummary.total}", policyFilter == "ALL", { policyFilter = "ALL" })
                    LfFilterChip("Needs review · ${view.appSummary.needsReview}", policyFilter == "REVIEW", { policyFilter = "REVIEW" })
                    LfFilterChip("Missing · ${view.appSummary.missing}", policyFilter == "MISSING", { policyFilter = "MISSING" })
                    LfFilterChip("Disabled · ${view.appSummary.disabled}", policyFilter == "DISABLED", { policyFilter = "DISABLED" })
                    LfFilterChip("Wi-Fi · ${view.appSummary.wifiOnly}", policyFilter == "WIFI_ONLY", { policyFilter = "WIFI_ONLY" })
                    LfFilterChip("Mobile data · ${view.appSummary.mobileDataOnly}", policyFilter == "MOBILE_DATA", { policyFilter = "MOBILE_DATA" })
                    LfFilterChip("Through VPN · ${view.appSummary.throughVpn}", policyFilter == "THROUGH_VPN", { policyFilter = "THROUGH_VPN" })
                    LfFilterChip("Bypass VPN · ${view.appSummary.bypassVpn}", policyFilter == "BYPASS_VPN", { policyFilter = "BYPASS_VPN" })
                    LfFilterChip("VPN default · ${view.appSummary.defaultVpn}", policyFilter == "VPN_DEFAULT", { policyFilter = "VPN_DEFAULT" })
                }
                if (view.appRuleViews.isEmpty()) {
                    LfCard(modifier = Modifier.fillMaxWidth()) {
                        LfEmptyState(
                            title = "No app policies saved",
                            message = "Select an installed app and choose a Network Connection (System Default, Wi-Fi Only, Mobile Data Only) and an independent VPN Routing option (Through VPN, Bypass VPN, Default VPN Policy). Policies are stored locally with the app version baseline.",
                            actionLabel = "Browse installed apps",
                            onAction = {
                                tab = 0
                                policyFilter = "ALL"
                            },
                        )
                    }
                } else if (filteredPolicies.isEmpty()) {
                    LfCard(modifier = Modifier.fillMaxWidth()) {
                        LfEmptyState(
                            title = "No policies match",
                            message = "Try another search or policy filter.",
                            actionLabel = "Clear filters",
                            onAction = {
                                query = ""
                                policyFilter = "ALL"
                            },
                        )
                    }
                } else {
                    filteredPolicies.forEach { ruleView ->
                        AppPolicyCard(
                            ruleView = ruleView,
                            icon = ruleView.installedApp?.let { icons[it.packageName] },
                            onToggle = { enabled -> viewModel.setEnabled(ruleView.rule.id, enabled) },
                            onEdit = {
                                dialogPackage = ruleView.rule.packageName
                                dialogRuleId = ruleView.rule.id
                            },
                            onApprove = {
                                scope.launch {
                                    when (val result = viewModel.approveBaseline(ruleView.rule.id)) {
                                        is EngineResult.Success -> viewModel.notify(
                                            "Approved installed baseline for ${ruleView.rule.name}.",
                                            com.localflow.android.model.UiMessageKind.SUCCESS,
                                        )
                                        is EngineResult.Failure -> viewModel.notify(result.error.userMessage)
                                    }
                                }
                            },
                            onDelete = { deleteRuleId = ruleView.rule.id },
                            onDetails = { onOpenDetails(ruleView.rule.id) },
                        )
                    }
                }
            }
            Text(
                text = "Network and VPN routing are stored independently. In Monitor Mode status stays CONFIGURED or DISABLED. With LocalFlow VPN connected, Through/Bypass VPN shows ROUTE_APPLIED because Android enforces the interface app list (system membership, not packet capture). Per-app Wi-Fi-only/mobile-only selection remains unsupported; missing packages are BLOCKED_OR_FAILED.",
                style = MaterialTheme.typography.bodySmall,
                color = LfPalette.FaintText,
                modifier = Modifier.padding(bottom = 10.dp),
            )
        }
    }

    if (dialogPackage != null || dialogRule != null) {
        AppPolicyDialog(
            installed = dialogApp,
            existingRule = dialogRule,
            network = view.network,
            vpn = view.vpn,
            operatingMode = view.operatingMode,
            packageState = dialogRuleId?.let { id ->
                view.appRuleViews.firstOrNull { it.rule.id == id }?.evaluation?.packageState
            } ?: if (dialogApp != null) PackageState.OK else PackageState.MISSING,
            vpnRuntime = view.vpnRuntime,
            activePlan = view.vpnPlan,
            ownPackageName = context.packageName,
            onDismiss = {
                dialogPackage = null
                dialogRuleId = null
            },
            onSave = { packageName, name, networkPolicy, vpnPolicy, description ->
                val existing = dialogRule
                val targetPackage = packageName.ifBlank { existing?.packageName.orEmpty() }
                viewModel.savePolicy(existing?.id, targetPackage, name, networkPolicy, vpnPolicy, description)
            },
            onSaved = {
                val wasNew = dialogRule == null
                dialogPackage = null
                dialogRuleId = null
                viewModel.notify(if (wasNew) "App policy saved." else "App policy updated.", com.localflow.android.model.UiMessageKind.SUCCESS)
            },
        )
    }

    if (deleteRule != null) {
        DeletePolicyDialog(
            rule = deleteRule,
            onDismiss = { deleteRuleId = null },
            onConfirm = { viewModel.deletePolicy(deleteRule.id) },
            onDeleted = {
                deleteRuleId = null
                viewModel.notify("App policy removed.", com.localflow.android.model.UiMessageKind.SUCCESS)
            },
        )
    }
}

@Composable
private fun LfIconButtonRefresh(onClick: () -> Unit) {
    com.localflow.android.designsystem.LfIconButton(
        icon = painterResource(R.drawable.ic_refresh),
        contentDescription = "Refresh application catalog",
        onClick = onClick,
    )
}

@Composable
private fun AppIcon(packageName: String, bitmap: Bitmap?, size: Int = 42) {
    Box(
        modifier = Modifier
            .size(size.dp)
            .clip(RoundedCornerShape(11.dp))
            .background(LfPalette.SurfaceAlt),
        contentAlignment = Alignment.Center,
    ) {
        if (bitmap != null) {
            Image(
                bitmap = bitmap.asImageBitmap(),
                contentDescription = null,
                modifier = Modifier.size((size - 8).dp).clip(RoundedCornerShape(8.dp)),
            )
        } else {
            Text(
                text = packageName.substringAfterLast('.').take(1).uppercase().ifBlank { "?" },
                style = MaterialTheme.typography.titleMedium,
                color = LfPalette.MutedText,
            )
        }
    }
}

@Composable
private fun InstalledAppCard(
    app: InstalledApp,
    icon: Bitmap?,
    managedRule: AppRule?,
    status: RuleStatus?,
    onSetPolicy: () -> Unit,
) {
    LfCard(modifier = Modifier.fillMaxWidth(), padding = androidx.compose.foundation.layout.PaddingValues(13.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            AppIcon(app.packageName, icon)
            Spacer(Modifier.width(11.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = app.label,
                        style = MaterialTheme.typography.titleMedium,
                        color = LfPalette.MainText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (app.isSystemApp) {
                        Spacer(Modifier.width(6.dp))
                        LfBadge("SYSTEM", LfPalette.MutedText)
                    }
                }
                Spacer(Modifier.height(2.dp))
                Text(
                    text = app.packageName,
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = LfMonoFamily),
                    color = LfPalette.MutedText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(4.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "v${app.versionName ?: "?"} (${app.versionCode ?: "?"})",
                        style = MaterialTheme.typography.labelSmall,
                        color = LfPalette.FaintText,
                    )
                    Spacer(Modifier.width(6.dp))
                    if (managedRule != null) {
                        LfBadge(
                            text = compactPolicyBadge(managedRule),
                            color = vpnPolicyColor(managedRule.vpnPolicy),
                        )
                        if (status != null) {
                            Spacer(Modifier.width(4.dp))
                            StatusBadge(status)
                        }
                    } else {
                        LfBadge("NO POLICY", LfPalette.MutedText)
                    }
                }
            }
            Spacer(Modifier.width(8.dp))
            LfTextButton(
                text = if (managedRule == null) "Set policy" else "Edit",
                onClick = onSetPolicy,
            )
        }
    }
}

@Composable
private fun AppPolicyCard(
    ruleView: AppRuleView,
    icon: Bitmap?,
    onToggle: (Boolean) -> Unit,
    onEdit: () -> Unit,
    onApprove: () -> Unit,
    onDelete: () -> Unit,
    onDetails: () -> Unit,
) {
    val rule = ruleView.rule
    val evaluation = ruleView.evaluation
    val installed = ruleView.installedApp
    LfCard(modifier = Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.Top) {
            AppIcon(rule.packageName, icon, size = 40)
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = rule.name,
                        style = MaterialTheme.typography.titleMedium,
                        color = LfPalette.MainText,
                        modifier = Modifier.weight(1f, fill = false),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.width(7.dp))
                    StatusBadge(evaluation.status)
                }
                Spacer(Modifier.height(2.dp))
                Text(
                    text = rule.packageName,
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = LfMonoFamily),
                    color = LfPalette.MutedText,
                )
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    LfBadge(rule.networkPolicy.badge, networkPolicyColor(rule.networkPolicy))
                    Spacer(Modifier.width(5.dp))
                    LfBadge(rule.vpnPolicy.badge, vpnPolicyColor(rule.vpnPolicy))
                    Spacer(Modifier.width(5.dp))
                    if (rule.enabled) {
                        LfBadge(evaluation.packageState.label, packageStateColor(evaluation.packageState))
                    } else {
                        LfBadge("DISABLED", LfPalette.FaintText)
                    }
                }
            }
            Spacer(Modifier.width(6.dp))
            LfSwitch(checked = rule.enabled, onCheckedChange = onToggle)
        }
        Spacer(Modifier.height(8.dp))
        Text(
            text = evaluation.detail,
            style = MaterialTheme.typography.bodySmall,
            color = LfPalette.MutedText,
        )
        if (rule.description.isNotBlank()) {
            Spacer(Modifier.height(4.dp))
            Text(
                text = rule.description,
                style = MaterialTheme.typography.bodySmall,
                color = LfPalette.MutedText,
            )
        }
        Spacer(Modifier.height(8.dp))
        LfInfoRow("Network connection", rule.networkPolicy.displayName)
        LfInfoRow("VPN routing", rule.vpnPolicy.displayName)
        LfInfoRow(
            "Execution",
            "${evaluation.combination.result.label} · ${evaluation.enforcementLabel}",
            valueColor = executionColor(evaluation.combination.result),
        )
        val baseline = rule.baseline
        LfInfoRow(
            "Approved baseline",
            if (baseline == null) {
                "None recorded"
            } else {
                "${baseline.versionName ?: "?"} (${baseline.versionCode})" +
                    (baseline.lastUpdateTime?.let { " · ${TimeFormatter.formatDateTime(it)}" } ?: "")
            },
            monospace = baseline != null,
        )
        LfInfoRow(
            "Installed package",
            if (installed == null) {
                "Not installed or not visible"
            } else {
                "${installed.versionName ?: "?"} (${installed.versionCode ?: "?"})"
            },
            valueColor = if (installed == null) LfPalette.Danger else LfPalette.MainText,
            monospace = installed != null,
        )
        if (rule.enabled && evaluation.packageState == PackageState.CHANGED && installed != null) {
            Spacer(Modifier.height(6.dp))
            LfBanner(
                text = evaluation.inspection.message,
                kind = LfBannerKind.WARNING,
                actionLabel = "Approve current baseline",
                onAction = onApprove,
            )
        }
        Spacer(Modifier.height(6.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            LfSecondaryButton(text = "Edit policy", onClick = onEdit)
            Spacer(Modifier.width(6.dp))
            LfSecondaryButton(text = "Details", onClick = onDetails)
            Spacer(Modifier.weight(1f))
            LfTextButton(text = "Delete", onClick = onDelete, color = LfPalette.Danger)
        }
    }
}

private fun compactPolicyBadge(rule: AppRule): String =
    "${rule.networkPolicy.badge} · ${rule.vpnPolicy.badge}"

internal fun networkPolicyColor(policy: NetworkPolicy): androidx.compose.ui.graphics.Color = when (policy) {
    NetworkPolicy.SYSTEM_DEFAULT -> LfPalette.MutedText
    NetworkPolicy.WIFI_ONLY -> LfPalette.Cyan
    NetworkPolicy.MOBILE_DATA_ONLY -> LfPalette.Purple
}

internal fun vpnPolicyColor(policy: VpnPolicy): androidx.compose.ui.graphics.Color = when (policy) {
    VpnPolicy.THROUGH_VPN -> LfPalette.PrimaryBlue
    VpnPolicy.BYPASS_VPN -> LfPalette.Cyan
    VpnPolicy.DEFAULT -> LfPalette.MutedText
}

internal fun executionColor(result: PolicyExecutionResult): androidx.compose.ui.graphics.Color = when (result) {
    PolicyExecutionResult.ENFORCED -> LfPalette.Success
    PolicyExecutionResult.PARTIALLY_SUPPORTED -> LfPalette.Warning
    PolicyExecutionResult.CONFIGURED_ONLY -> LfPalette.MutedText
    PolicyExecutionResult.BLOCKED -> LfPalette.Danger
    PolicyExecutionResult.UNSUPPORTED -> LfPalette.Warning
    PolicyExecutionResult.VERIFICATION_REQUIRED -> LfPalette.Cyan
}

@Composable
private fun AppPolicyDialog(
    installed: InstalledApp?,
    existingRule: AppRule?,
    network: NetworkSnapshot,
    vpn: VpnObservation,
    operatingMode: com.localflow.android.model.OperatingMode,
    packageState: PackageState,
    vpnRuntime: VpnRuntimeSnapshot,
    activePlan: VpnPolicyPlan?,
    ownPackageName: String,
    onDismiss: () -> Unit,
    onSave: suspend (String, String?, NetworkPolicy, VpnPolicy, String) -> EngineResult<AppRule>,
    onSaved: () -> Unit,
) {
    var name by remember(existingRule?.id, installed?.packageName) {
        mutableStateOf(existingRule?.name ?: installed?.label.orEmpty())
    }
    var networkPolicy by remember(existingRule?.id) {
        mutableStateOf(existingRule?.networkPolicy ?: NetworkPolicy.SYSTEM_DEFAULT)
    }
    var vpnPolicy by remember(existingRule?.id) {
        mutableStateOf(existingRule?.vpnPolicy ?: VpnPolicy.DEFAULT)
    }
    var description by remember(existingRule?.id) { mutableStateOf(existingRule?.description.orEmpty()) }
    var formError by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val packageName = existingRule?.packageName ?: installed?.packageName.orEmpty()
    val evaluation = AppPolicyEvaluator.evaluate(
        selection = AppPolicySelection(networkPolicy, vpnPolicy),
        enabled = existingRule?.enabled ?: true,
        context = PolicyEvaluationContext(
            operatingMode = operatingMode,
            localFlowVpnAvailable = vpnRuntime.engineAvailable,
            localFlowOwnsActiveVpn = vpn.owner == com.localflow.android.model.VpnOwnerCategory.LOCALFLOW ||
                vpnRuntime.ownsActiveVpn,
            wifiAvailable = if (network.isObserved) {
                network.nonVpnNetworks.any { it.transports.contains(com.localflow.android.model.NetworkTransport.WIFI) }
            } else {
                null
            },
            cellularAvailable = if (network.isObserved) {
                network.nonVpnNetworks.any { it.transports.contains(com.localflow.android.model.NetworkTransport.CELLULAR) }
            } else {
                null
            },
            vpn = vpn,
            packageState = packageState,
            ownPackageName = ownPackageName,
            vpnRuntime = vpnRuntime,
            activePlan = activePlan,
            lockdownEnabled = vpnRuntime.lockdownEnabled,
        ),
        packageName = packageName.takeIf { it.isNotBlank() },
    )

    LfDialog(
        title = if (existingRule == null) "Set app policy" else "Edit app policy",
        subtitle = if (packageName.isNotBlank()) packageName else "Package unavailable",
        onDismiss = { if (!saving) onDismiss() },
        confirmLabel = if (saving) "Saving…" else if (existingRule == null) "Save policy" else "Save changes",
        confirmEnabled = !saving && packageName.isNotBlank(),
        onConfirm = {
            if (!saving) {
                saving = true
                formError = null
                scope.launch {
                    val result = onSave(packageName, name.ifBlank { null }, networkPolicy, vpnPolicy, description)
                    saving = false
                    when (result) {
                        is EngineResult.Success -> onSaved()
                        is EngineResult.Failure -> formError = result.error.userMessage
                    }
                }
            }
        },
        content = {
            val appLabel = installed?.label ?: existingRule?.name ?: packageName
            Text(
                text = appLabel,
                style = MaterialTheme.typography.titleMedium,
                color = LfPalette.MainText,
            )
            if (installed != null) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "Installed version ${installed.versionName ?: "?"} (${installed.versionCode ?: "?"})" +
                        if (installed.isSystemApp) " · system app" else "",
                    style = MaterialTheme.typography.bodySmall,
                    color = LfPalette.MutedText,
                )
            } else {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "The managed package is not installed or not visible under Android package visibility rules. You can still edit the saved policy; status will remain BLOCKED_OR_FAILED.",
                    style = MaterialTheme.typography.bodySmall,
                    color = LfPalette.Warning,
                )
            }
            if (formError != null) {
                Spacer(Modifier.height(8.dp))
                LfBanner(text = formError.orEmpty(), kind = LfBannerKind.DANGER)
            }
            Spacer(Modifier.height(10.dp))
            PolicySectionHeader(
                title = "Network Connection",
                caption = "Which underlying network the application should use.",
            )
            Spacer(Modifier.height(5.dp))
            NetworkPolicy.entries.forEach { option ->
                LfSelectableRow(
                    title = option.displayName,
                    subtitle = option.explanation,
                    selected = networkPolicy == option,
                    onClick = { networkPolicy = option },
                    modifier = Modifier.padding(bottom = 6.dp),
                    trailing = {
                        LfBadge(option.badge, networkPolicyColor(option))
                    },
                )
            }
            Spacer(Modifier.height(10.dp))
            PolicySectionHeader(
                title = "VPN Routing",
                caption = "Include, exclude, or follow the VPN. This is independent of the network choice.",
            )
            Spacer(Modifier.height(5.dp))
            VpnPolicy.entries.forEach { option ->
                LfSelectableRow(
                    title = option.displayName,
                    subtitle = option.explanation,
                    selected = vpnPolicy == option,
                    onClick = { vpnPolicy = option },
                    modifier = Modifier.padding(bottom = 6.dp),
                    trailing = {
                        LfBadge(option.badge, vpnPolicyColor(option))
                    },
                )
            }
            Spacer(Modifier.height(8.dp))
            PolicyCombinationSummary(evaluation)
            Spacer(Modifier.height(4.dp))
            LfTextField(
                value = name,
                onValueChange = { name = it.take(80) },
                label = "Display name (optional)",
                enabled = !saving,
            )
            Spacer(Modifier.height(8.dp))
            LfTextField(
                value = description,
                onValueChange = { description = it.take(300) },
                label = "Note (optional)",
                placeholder = "Why this policy is saved",
                enabled = !saving,
                singleLine = false,
                minLines = 2,
            )
            Spacer(Modifier.height(8.dp))
            LfBanner(
                text = "Both selections are saved independently with the package baseline. Monitor Mode does not enforce app routing or bypass a third-party VPN. LocalFlow VPN Mode enforces the VPN include/exclude decision in its own WireGuard interface plan when connected; per-app Wi-Fi-only/mobile-only transport selection remains unsupported and is saved only.",
                kind = LfBannerKind.INFO,
            )
        },
    )
}

@Composable
private fun DeletePolicyDialog(
    rule: AppRule,
    onDismiss: () -> Unit,
    onConfirm: suspend () -> EngineResult<Unit>,
    onDeleted: () -> Unit,
) {
    var deleting by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    LfDialog(
        title = "Delete app policy?",
        subtitle = "The app itself is not affected.",
        onDismiss = { if (!deleting) onDismiss() },
        confirmLabel = if (deleting) "Deleting…" else "Delete policy",
        destructive = true,
        confirmEnabled = !deleting,
        onConfirm = {
            if (!deleting) {
                deleting = true
                error = null
                scope.launch {
                    when (val result = onConfirm()) {
                        is EngineResult.Success -> {
                            deleting = false
                            onDeleted()
                        }
                        is EngineResult.Failure -> {
                            deleting = false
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
            Text(rule.name, style = MaterialTheme.typography.titleMedium, color = LfPalette.MainText)
            Spacer(Modifier.height(3.dp))
            Text(
                text = rule.packageName,
                style = MaterialTheme.typography.bodySmall.copy(fontFamily = LfMonoFamily),
                color = LfPalette.MutedText,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = "The saved policy (${rule.selection.summaryLabel}) and its approved baseline will be removed. The application remains installed.",
                style = MaterialTheme.typography.bodySmall,
                color = LfPalette.MutedText,
            )
        },
    )
}

@Composable
private fun PolicySectionHeader(title: String, caption: String) {
    Column {
        Text(title, style = MaterialTheme.typography.titleSmall, color = LfPalette.MainText)
        Spacer(Modifier.height(2.dp))
        Text(caption, style = MaterialTheme.typography.bodySmall, color = LfPalette.FaintText)
    }
}

/** Honest explanation of the selected combination: enforced, partial, saved only, or unsupported. */
@Composable
private fun PolicyCombinationSummary(evaluation: AppPolicyEvaluation) {
    val color = executionColor(evaluation.result)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(LfPalette.SurfaceAlt)
            .padding(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            LfBadge(evaluation.result.badge, color)
            Spacer(Modifier.width(8.dp))
            Text(
                text = evaluation.result.label,
                style = MaterialTheme.typography.labelLarge,
                color = color,
            )
        }
        Spacer(Modifier.height(5.dp))
        Text(
            text = evaluation.reason,
            style = MaterialTheme.typography.bodySmall,
            color = LfPalette.MutedText,
        )
        evaluation.conflicts
            .filter { it.severity == PolicyConflictSeverity.WARNING }
            .forEach { conflict ->
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "• ${conflict.message}",
                    style = MaterialTheme.typography.bodySmall,
                    color = LfPalette.Warning,
                )
            }
    }
}
