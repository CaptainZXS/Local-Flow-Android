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
import com.localflow.android.model.AppPolicy
import com.localflow.android.model.AppRule
import com.localflow.android.model.AppRuleView
import com.localflow.android.model.InstalledApp
import com.localflow.android.model.PackageState
import com.localflow.android.model.RuleStatus
import kotlinx.coroutines.launch

@Composable
fun AppsScreen(viewModel: AppsViewModel = hiltViewModel()) {
    val view by viewModel.view.collectAsStateWithLifecycle()
    val icons by viewModel.icons.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()
    LfMessageEffect(message, viewModel::consumeMessage)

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
            "THROUGH_VPN" -> rule.policy == AppPolicy.THROUGH_VPN
            "WI_FI_ONLY" -> rule.policy == AppPolicy.WI_FI_ONLY
            "DEFAULT" -> rule.policy == AppPolicy.DEFAULT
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
                text = "Android package visibility limits discovery to launcher-visible applications; LocalFlow does not request QUERY_ALL_PACKAGES. Saved policies are preferences in Monitor Mode and do not force an app outside a third-party VPN.",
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
                    LfFilterChip("THROUGH VPN · ${view.appSummary.throughVpn}", policyFilter == "THROUGH_VPN", { policyFilter = "THROUGH_VPN" })
                    LfFilterChip("WI-FI ONLY · ${view.appSummary.wifiOnly}", policyFilter == "WI_FI_ONLY", { policyFilter = "WI_FI_ONLY" })
                    LfFilterChip("DEFAULT · ${view.appSummary.defaultPolicy}", policyFilter == "DEFAULT", { policyFilter = "DEFAULT" })
                }
                if (view.appRuleViews.isEmpty()) {
                    LfCard(modifier = Modifier.fillMaxWidth()) {
                        LfEmptyState(
                            title = "No app policies saved",
                            message = "Select an installed app and assign THROUGH VPN, WI-FI ONLY (BYPASS VPN), or DEFAULT. Policies are stored locally with the app version baseline.",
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
                        )
                    }
                }
            }
            Text(
                text = "Policy labels use the exact product terminology: THROUGH VPN, WI-FI ONLY (BYPASS VPN), DEFAULT. Monitor Mode status stays CONFIGURED or DISABLED; missing packages are BLOCKED_OR_FAILED.",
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
            onDismiss = {
                dialogPackage = null
                dialogRuleId = null
            },
            onSave = { packageName, name, policy, description ->
                val existing = dialogRule
                val targetPackage = packageName.ifBlank { existing?.packageName.orEmpty() }
                viewModel.savePolicy(existing?.id, targetPackage, name, policy, description)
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
                            text = managedRule.policy.shortBadge,
                            color = policyColor(managedRule.policy),
                        )
                        if (status != null) {
                            Spacer(Modifier.width(4.dp))
                            StatusBadge(status)
                        }
                    } else {
                        LfBadge("DEFAULT", LfPalette.MutedText)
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
                    LfBadge(rule.policy.shortBadge, policyColor(rule.policy))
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
        LfInfoRow("Policy", rule.policy.displayName)
        LfInfoRow("Enforcement", evaluation.enforcementLabel, valueColor = LfPalette.Warning)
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
            Spacer(Modifier.weight(1f))
            LfTextButton(text = "Delete", onClick = onDelete, color = LfPalette.Danger)
        }
    }
}

private fun policyColor(policy: AppPolicy): androidx.compose.ui.graphics.Color = when (policy) {
    AppPolicy.THROUGH_VPN -> LfPalette.PrimaryBlue
    AppPolicy.WI_FI_ONLY -> LfPalette.Cyan
    AppPolicy.DEFAULT -> LfPalette.MutedText
}

@Composable
private fun AppPolicyDialog(
    installed: InstalledApp?,
    existingRule: AppRule?,
    onDismiss: () -> Unit,
    onSave: suspend (String, String?, AppPolicy, String) -> EngineResult<AppRule>,
    onSaved: () -> Unit,
) {
    var name by remember(existingRule?.id, installed?.packageName) {
        mutableStateOf(existingRule?.name ?: installed?.label.orEmpty())
    }
    var policy by remember(existingRule?.id) { mutableStateOf(existingRule?.policy ?: AppPolicy.DEFAULT) }
    var description by remember(existingRule?.id) { mutableStateOf(existingRule?.description.orEmpty()) }
    var formError by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val packageName = existingRule?.packageName ?: installed?.packageName.orEmpty()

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
                    val result = onSave(packageName, name.ifBlank { null }, policy, description)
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
            Text("Policy", style = MaterialTheme.typography.labelMedium, color = LfPalette.MutedText)
            Spacer(Modifier.height(5.dp))
            AppPolicy.entries.forEach { option ->
                LfSelectableRow(
                    title = option.displayName,
                    subtitle = option.explanation,
                    selected = policy == option,
                    onClick = { policy = option },
                    modifier = Modifier.padding(bottom = 6.dp),
                    trailing = {
                        LfBadge(option.shortBadge, policyColor(option))
                    },
                )
            }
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
                text = "This saves a local preference and package baseline. Monitor Mode does not enforce app routing or bypass a third-party VPN.",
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
                text = "The saved policy (${rule.policy.displayName}) and its approved baseline will be removed. The application remains installed.",
                style = MaterialTheme.typography.bodySmall,
                color = LfPalette.MutedText,
            )
        },
    )
}
