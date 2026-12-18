package com.localflow.android.feature.rules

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
import com.localflow.android.common.IpV4
import com.localflow.android.common.LocalFlowError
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
import com.localflow.android.designsystem.LfSelectField
import com.localflow.android.designsystem.LfSelectOption
import com.localflow.android.designsystem.LfSwitch
import com.localflow.android.designsystem.LfTextButton
import com.localflow.android.designsystem.LfTextField
import com.localflow.android.designsystem.StatusBadge
import com.localflow.android.designsystem.R
import com.localflow.android.model.IpPolicy
import com.localflow.android.model.IpRule
import com.localflow.android.model.IpRuleDraft
import com.localflow.android.model.IpRuleView
import com.localflow.android.model.RuleStatus
import kotlinx.coroutines.launch

@Composable
fun RulesScreen(
    viewModel: RulesViewModel = hiltViewModel(),
    openAddOnStart: Boolean = false,
    onDiagnose: (host: String, port: Int?, ruleId: String) -> Unit = { _, _, _ -> },
) {
    val view by viewModel.view.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()
    LfMessageEffect(message, viewModel::consumeMessage)

    var query by rememberSaveable { mutableStateOf("") }
    var statusFilter by rememberSaveable { mutableStateOf("ALL") }
    var policyFilter by rememberSaveable { mutableStateOf("ALL") }
    var editorOpen by rememberSaveable { mutableStateOf(openAddOnStart) }
    var editingRuleId by rememberSaveable { mutableStateOf<String?>(null) }
    var deletingRuleId by rememberSaveable { mutableStateOf<String?>(null) }

    val rules = view.ipRuleViews
    val editingRule = editingRuleId?.let { id -> rules.firstOrNull { it.rule.id == id }?.rule }
    val deletingRule = deletingRuleId?.let { id -> rules.firstOrNull { it.rule.id == id }?.rule }

    val filtered = rules.filter { ruleView ->
        val rule = ruleView.rule
        val matchesQuery = query.isBlank() ||
            rule.name.contains(query.trim(), ignoreCase = true) ||
            rule.ip.contains(query.trim(), ignoreCase = true) ||
            rule.description.contains(query.trim(), ignoreCase = true)
        val matchesStatus = when (statusFilter) {
            "CONFIGURED" -> ruleView.evaluation.status == RuleStatus.CONFIGURED
            "PLANNED" -> ruleView.evaluation.status == RuleStatus.PLANNED
            "DISABLED" -> ruleView.evaluation.status == RuleStatus.DISABLED
            "FAILED" -> ruleView.evaluation.status == RuleStatus.BLOCKED_OR_FAILED
            else -> true
        }
        val matchesPolicy = when (policyFilter) {
            "BYPASS_VPN" -> rule.policy == IpPolicy.BYPASS_VPN
            "THROUGH_VPN" -> rule.policy == IpPolicy.THROUGH_VPN
            else -> true
        }
        matchesQuery && matchesStatus && matchesPolicy
    }

    Box(modifier = Modifier.fillMaxSize().background(LfPalette.Background)) {
        if (view.isLoading) {
            LfLoadingState(modifier = Modifier.align(Alignment.Center), label = "Loading IP rules…")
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
                title = "IP Rules",
                subtitle = "Saved host policies and monitoring targets · ${view.ipSummary.total} total",
                actions = {
                    LfPrimaryButton(
                        text = "Add rule",
                        onClick = {
                            editingRuleId = null
                            editorOpen = true
                        },
                        icon = painterResource(R.drawable.ic_add),
                    )
                },
            )
            LfBanner(
                text = "Monitor Mode stores each rule as configuration only. LocalFlow does not change Android's routing table, install /32 routes, or bypass a third-party VPN. THROUGH_VPN rules are reserved and stay PLANNED.",
                kind = LfBannerKind.INFO,
                title = "Configuration only in Monitor Mode",
            )
            LfSearchField(value = query, onValueChange = { query = it }, placeholder = "Search name, IP address, or description")
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                LfFilterChip("All · ${view.ipSummary.total}", statusFilter == "ALL", { statusFilter = "ALL" })
                LfFilterChip("Configured · ${view.ipSummary.configured}", statusFilter == "CONFIGURED", { statusFilter = "CONFIGURED" })
                LfFilterChip("Planned · ${view.ipSummary.planned}", statusFilter == "PLANNED", { statusFilter = "PLANNED" })
                LfFilterChip("Disabled · ${view.ipSummary.disabled}", statusFilter == "DISABLED", { statusFilter = "DISABLED" })
                LfFilterChip("Failing · ${view.ipSummary.failing}", statusFilter == "FAILED", { statusFilter = "FAILED" })
            }
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                LfFilterChip("All policies", policyFilter == "ALL", { policyFilter = "ALL" })
                LfFilterChip("BYPASS_VPN", policyFilter == "BYPASS_VPN", { policyFilter = "BYPASS_VPN" })
                LfFilterChip("THROUGH_VPN · PLANNED", policyFilter == "THROUGH_VPN", { policyFilter = "THROUGH_VPN" })
            }
            if (rules.isEmpty()) {
                LfCard(modifier = Modifier.fillMaxWidth()) {
                    LfEmptyState(
                        title = "No IP rules yet",
                        message = "Add a local IPv4 address to keep as a monitoring target or saved bypass preference. Rules are validated, persisted, and shown with their real current status.",
                        actionLabel = "Add IP rule",
                        onAction = {
                            editingRuleId = null
                            editorOpen = true
                        },
                    )
                }
            } else if (filtered.isEmpty()) {
                LfCard(modifier = Modifier.fillMaxWidth()) {
                    LfEmptyState(
                        title = "No rules match these filters",
                        message = "Try another search term or clear the status and policy filters.",
                        actionLabel = "Clear filters",
                        onAction = {
                            query = ""
                            statusFilter = "ALL"
                            policyFilter = "ALL"
                        },
                    )
                }
            } else {
                filtered.forEach { ruleView ->
                    IpRuleCard(
                        ruleView = ruleView,
                        onToggle = { enabled -> viewModel.setEnabled(ruleView.rule.id, enabled) },
                        onEdit = {
                            editingRuleId = ruleView.rule.id
                            editorOpen = true
                        },
                        onDelete = { deletingRuleId = ruleView.rule.id },
                        onDiagnose = {
                            onDiagnose(ruleView.rule.ip, ruleView.rule.port, ruleView.rule.id)
                        },
                    )
                }
            }
            Text(
                text = "Rules apply to literal IPv4 addresses only. Diagnose opens a real TCP probe from Diagnostics; it never marks a rule verified without a successful connection.",
                style = MaterialTheme.typography.bodySmall,
                color = LfPalette.FaintText,
                modifier = Modifier.padding(bottom = 10.dp),
            )
        }
    }

    if (editorOpen) {
        IpRuleEditorDialog(
            initial = editingRule,
            onDismiss = {
                editorOpen = false
                editingRuleId = null
            },
            onSave = { draft -> viewModel.saveRule(editingRule?.id, draft) },
            onSaved = {
                editorOpen = false
                editingRuleId = null
                viewModel.notify(if (editingRule == null) "IP rule added." else "IP rule updated.", com.localflow.android.model.UiMessageKind.SUCCESS)
            },
        )
    }

    if (deletingRule != null) {
        DeleteRuleDialog(
            rule = deletingRule,
            onDismiss = { deletingRuleId = null },
            onConfirm = { viewModel.deleteRule(deletingRule.id) },
            onDeleted = {
                deletingRuleId = null
                viewModel.notify("IP rule removed.", com.localflow.android.model.UiMessageKind.SUCCESS)
            },
            onError = { error -> viewModel.notify(error) },
        )
    }
}

@Composable
private fun IpRuleCard(
    ruleView: IpRuleView,
    onToggle: (Boolean) -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onDiagnose: () -> Unit,
) {
    val rule = ruleView.rule
    val evaluation = ruleView.evaluation
    LfCard(modifier = Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.Top) {
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = rule.name,
                        style = MaterialTheme.typography.titleMedium,
                        color = LfPalette.MainText,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    Spacer(Modifier.width(8.dp))
                    StatusBadge(evaluation.status)
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    text = if (rule.port != null) "${rule.ip}:${rule.port}" else rule.ip,
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontFamily = LfMonoFamily,
                        fontWeight = FontWeight.Medium,
                    ),
                    color = LfPalette.Cyan,
                )
                if (rule.description.isNotBlank()) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = rule.description,
                        style = MaterialTheme.typography.bodySmall,
                        color = LfPalette.MutedText,
                    )
                }
            }
            Spacer(Modifier.width(8.dp))
            Column(horizontalAlignment = Alignment.End) {
                LfBadge(
                    text = rule.policy.badge,
                    color = if (rule.policy == IpPolicy.THROUGH_VPN) LfPalette.Purple else LfPalette.PrimaryBlue,
                )
                Spacer(Modifier.height(4.dp))
                LfSwitch(checked = rule.enabled, onCheckedChange = onToggle)
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(
            text = evaluation.detail,
            style = MaterialTheme.typography.bodySmall,
            color = LfPalette.MutedText,
        )
        Spacer(Modifier.height(8.dp))
        LfInfoRow("Enforcement", evaluation.enforcementLabel, valueColor = LfPalette.Warning)
        LfInfoRow("Network", evaluation.networkLabel)
        LfInfoRow("Next hop", evaluation.nextHopLabel)
        evaluation.lastDiagnosticSummary?.let { summary ->
            Spacer(Modifier.height(4.dp))
            LfBanner(text = summary, kind = LfBannerKind.INFO)
        }
        Spacer(Modifier.height(6.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            LfSecondaryButton(text = "Diagnose", onClick = onDiagnose)
            Spacer(Modifier.weight(1f))
            LfTextButton(text = "Edit", onClick = onEdit)
            LfTextButton(text = "Delete", onClick = onDelete, color = LfPalette.Danger)
        }
    }
}

@Composable
private fun IpRuleEditorDialog(
    initial: IpRule?,
    onDismiss: () -> Unit,
    onSave: suspend (IpRuleDraft) -> EngineResult<IpRule>,
    onSaved: () -> Unit,
) {
    var name by remember(initial?.id) { mutableStateOf(initial?.name.orEmpty()) }
    var ip by remember(initial?.id) { mutableStateOf(initial?.ip.orEmpty()) }
    var portText by remember(initial?.id) { mutableStateOf(initial?.port?.toString().orEmpty()) }
    var policy by remember(initial?.id) { mutableStateOf(initial?.policy ?: IpPolicy.BYPASS_VPN) }
    var description by remember(initial?.id) { mutableStateOf(initial?.description.orEmpty()) }
    var ipError by remember { mutableStateOf<String?>(null) }
    var portError by remember { mutableStateOf<String?>(null) }
    var formError by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    fun submit() {
        var valid = true
        val ipCheck = IpV4.validate(ip)
        if (ipCheck is IpV4.Result.Invalid) {
            ipError = ipCheck.reason
            valid = false
        } else {
            ipError = null
        }
        val port: Int? = if (portText.isBlank()) {
            portError = null
            null
        } else {
            val parsed = portText.trim().toIntOrNull()
            if (parsed == null || parsed !in 1..65535) {
                portError = "Port must be between 1 and 65535, or leave blank."
                valid = false
                null
            } else {
                portError = null
                parsed
            }
        }
        if (!valid || saving) return
        saving = true
        formError = null
        scope.launch {
            val result = onSave(
                IpRuleDraft(
                    name = name,
                    ip = (ipCheck as IpV4.Result.Valid).canonical,
                    port = port,
                    policy = policy,
                    description = description,
                ),
            )
            saving = false
            when (result) {
                is EngineResult.Success -> onSaved()
                is EngineResult.Failure -> {
                    val error = result.error
                    if (error is LocalFlowError.Validation && error.field == "ip") {
                        ipError = error.userMessage
                    } else if (error is LocalFlowError.Validation && error.field == "port") {
                        portError = error.userMessage
                    } else {
                        formError = error.userMessage
                    }
                }
            }
        }
    }

    LfDialog(
        title = if (initial == null) "Add IP rule" else "Edit IP rule",
        subtitle = "Stored locally as a configuration rule. Monitor Mode never modifies routes.",
        onDismiss = { if (!saving) onDismiss() },
        confirmLabel = if (saving) "Saving…" else if (initial == null) "Add rule" else "Save changes",
        onConfirm = ::submit,
        confirmEnabled = !saving,
        content = {
            if (formError != null) {
                LfBanner(text = formError.orEmpty(), kind = LfBannerKind.DANGER)
                Spacer(Modifier.height(10.dp))
            }
            LfTextField(
                value = name,
                onValueChange = { name = it },
                label = "Name (optional)",
                placeholder = "e.g., Media server",
                enabled = !saving,
                supportingText = "Defaults to the IP address when left blank.",
            )
            Spacer(Modifier.height(8.dp))
            LfTextField(
                value = ip,
                onValueChange = { value ->
                    ip = value
                    ipError = null
                },
                label = "IPv4 address",
                placeholder = "192.168.0.104",
                enabled = !saving,
                error = ipError,
                supportingText = "Literal IPv4 address only. No hostnames, DNS names, CIDR ranges, or IPv6.",
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            )
            Spacer(Modifier.height(8.dp))
            LfTextField(
                value = portText,
                onValueChange = { value ->
                    portText = value.filter { it.isDigit() }.take(5)
                    portError = null
                },
                label = "TCP port (optional)",
                placeholder = "e.g., 8096",
                enabled = !saving,
                error = portError,
                supportingText = "Used as the default port when a diagnostic starts from this rule.",
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            )
            Spacer(Modifier.height(8.dp))
            LfSelectField(
                label = "Policy",
                selectedLabel = policy.title,
                options = listOf(
                    LfSelectOption(
                        value = IpPolicy.BYPASS_VPN.name,
                        label = IpPolicy.BYPASS_VPN.title,
                        supporting = "Saved preference for keeping this host on the physical network. Not enforced in Monitor Mode.",
                    ),
                    LfSelectOption(
                        value = IpPolicy.THROUGH_VPN.name,
                        label = IpPolicy.THROUGH_VPN.title,
                        supporting = "Reserved for a future VPN Mode. Stored and shown as PLANNED; never enforced by this build.",
                    ),
                ),
                onSelect = { value ->
                    policy = IpPolicy.entries.firstOrNull { it.name == value } ?: IpPolicy.BYPASS_VPN
                },
                enabled = !saving,
            )
            Spacer(Modifier.height(8.dp))
            LfTextField(
                value = description,
                onValueChange = { description = it.take(300) },
                label = "Description (optional)",
                placeholder = "Why is this host managed?",
                enabled = !saving,
                singleLine = false,
                minLines = 2,
            )
        },
    )
}

@Composable
private fun DeleteRuleDialog(
    rule: IpRule,
    onDismiss: () -> Unit,
    onConfirm: suspend () -> EngineResult<Unit>,
    onDeleted: () -> Unit,
    onError: (String) -> Unit,
) {
    var deleting by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    LfDialog(
        title = "Delete IP rule?",
        subtitle = "This removes the saved rule and cannot be undone.",
        onDismiss = { if (!deleting) onDismiss() },
        confirmLabel = if (deleting) "Deleting…" else "Delete rule",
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
                            onError(result.error.userMessage)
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
                text = rule.name,
                style = MaterialTheme.typography.titleMedium,
                color = LfPalette.MainText,
            )
            Spacer(Modifier.height(3.dp))
            Text(
                text = if (rule.port != null) "${rule.ip}:${rule.port}" else rule.ip,
                style = MaterialTheme.typography.bodyMedium.copy(fontFamily = LfMonoFamily),
                color = LfPalette.Cyan,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = "Diagnostic history entries for this address are kept in Diagnostics history.",
                style = MaterialTheme.typography.bodySmall,
                color = LfPalette.MutedText,
            )
        },
    )
}
