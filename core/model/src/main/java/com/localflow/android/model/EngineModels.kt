package com.localflow.android.model

import com.localflow.android.common.TimeFormatter

enum class LogSeverity(val wire: String) {
    DEBUG("debug"),
    INFO("info"),
    WARN("warn"),
    ERROR("error");

    fun passes(configured: String): Boolean {
        val threshold = entries.firstOrNull { it.wire == configured } ?: INFO
        return ordinal >= threshold.ordinal
    }
}

data class LogEntry(
    val timestampEpochMs: Long,
    val severity: LogSeverity,
    val component: String,
    val event: String,
    val errorDetail: String? = null,
) {
    fun toLine(): String = buildString {
        append(TimeFormatter.toIso(timestampEpochMs))
        append(' ').append(severity.wire.uppercase())
        append(' ').append(component)
        append(" — ").append(event)
        if (!errorDetail.isNullOrBlank()) append(" | ").append(errorDetail.replace('\n', ' '))
    }
}

data class ActivityItem(
    val timestampEpochMs: Long,
    val severity: LogSeverity,
    val message: String,
)

data class IpRuleEvaluation(
    val status: RuleStatus,
    val detail: String,
    val enforcementLabel: String,
    val networkLabel: String,
    val nextHopLabel: String,
    val lastDiagnosticSummary: String? = null,
    val lastVerifiedEpochMs: Long? = null,
)

data class IpRuleView(
    val rule: IpRule,
    val evaluation: IpRuleEvaluation,
    val latestDiagnostic: DiagnosticReport? = null,
)

data class AppRuleEvaluation(
    val status: RuleStatus,
    val detail: String,
    val enforcementLabel: String,
    val packageState: PackageState,
    val inspection: PackageInspection,
    val combination: AppPolicyEvaluation,
) {
    val executionResult: PolicyExecutionResult get() = combination.result
    val conflicts: List<PolicyConflict> get() = combination.conflicts
}

data class AppRuleView(
    val rule: AppRule,
    val evaluation: AppRuleEvaluation,
    val installedApp: InstalledApp? = null,
) {
    val selection: AppPolicySelection get() = rule.selection
}

data class IpSummary(
    val total: Int = 0,
    val configured: Int = 0,
    val planned: Int = 0,
    val disabled: Int = 0,
    val failing: Int = 0,
    val working: Int = 0,
) {
    val pending: Int get() = planned
    val enabledTotal: Int get() = configured + planned + failing
}

data class AppSummary(
    val total: Int = 0,
    val systemDefault: Int = 0,
    val wifiOnly: Int = 0,
    val mobileDataOnly: Int = 0,
    val throughVpn: Int = 0,
    val bypassVpn: Int = 0,
    val defaultVpn: Int = 0,
    val disabled: Int = 0,
    val failures: Int = 0,
    val needsReview: Int = 0,
    val missing: Int = 0,
) {
    val enabled: Int get() = total - disabled
}

data class UiMessage(
    val id: Long,
    val text: String,
    val kind: UiMessageKind = UiMessageKind.INFO,
)

data class ExportSummary(
    val ipRuleCount: Int,
    val appRuleCount: Int,
    val bytesWritten: Int,
)

data class ImportSummary(
    val importedSettings: Boolean,
    val importedIpRules: Int,
    val skippedIpRules: Int,
    val importedAppRules: Int,
    val skippedAppRules: Int,
    val skippedWindowsAppRules: Int,
    val truncatedAppRules: Int,
    val repairs: List<String> = emptyList(),
    val warnings: List<String> = emptyList(),
) {
    fun summaryText(): String = buildString {
        append("Configuration imported: ")
        append(importedIpRules).append(" IP rule")
        if (importedIpRules != 1) append('s')
        append(", ")
        append(importedAppRules).append(" app polic")
        append(if (importedAppRules == 1) "y" else "ies")
        if (importedSettings) append(", settings restored")
        val skipped = skippedIpRules + skippedAppRules + skippedWindowsAppRules
        if (skipped > 0) {
            append("; ").append(skipped).append(" skipped")
            val details = buildList {
                if (skippedIpRules > 0) add("$skippedIpRules invalid IP rule(s)")
                if (skippedAppRules > 0) add("$skippedAppRules invalid app polic(ies)")
                if (skippedWindowsAppRules > 0) add("$skippedWindowsAppRules Windows executable app polic(ies)")
            }
            if (details.isNotEmpty()) append(" (").append(details.joinToString(", ")).append(")")
        }
        if (truncatedAppRules > 0) {
            append("; ").append(truncatedAppRules).append(" app policies truncated at 256")
        }
        if (repairs.isNotEmpty()) {
            append("; ").append(repairs.size).append(" value(s) normalized")
        }
    }

    fun detailLines(): List<String> = buildList {
        add(summaryText())
        warnings.forEach { add("Warning: $it") }
        repairs.forEach { add("Normalized: $it") }
    }

    companion object {
        fun skippedWindowsAppRules(count: Int): String =
            "$count app policies skipped (platform-specific executable paths are not portable)"
    }
}

data class EngineView(
    val isLoading: Boolean = true,
    val operatingMode: OperatingMode = OperatingMode.MONITOR,
    val localFlowVpnAvailable: Boolean = false,
    val settings: Settings = Settings.Defaults,
    val network: NetworkSnapshot = NetworkSnapshot(),
    val vpn: VpnObservation = VpnObservation(),
    val vpnRuntime: VpnRuntimeSnapshot = VpnRuntimeSnapshot(),
    /** The plan compiled from the current saved policies; may differ from activePlan until applied. */
    val vpnPlan: VpnPolicyPlan? = null,
    val onboarding: OnboardingState = OnboardingState(),
    val ipRuleViews: List<IpRuleView> = emptyList(),
    val ipSummary: IpSummary = IpSummary(),
    val appRuleViews: List<AppRuleView> = emptyList(),
    val appSummary: AppSummary = AppSummary(),
    val catalog: CatalogSnapshot = CatalogSnapshot(),
    val installedApps: List<InstalledApp> = emptyList(),
    val diagnosticHistory: List<DiagnosticReport> = emptyList(),
    val latestDiagnostic: DiagnosticReport? = null,
    val activity: List<ActivityItem> = emptyList(),
    val logs: List<LogEntry> = emptyList(),
    val lastReconcileEpochMs: Long? = null,
    val lastNetworkChangeEpochMs: Long? = null,
    val reconcileReason: String = "",
    val reconcileCount: Long = 0L,
    val engineError: String? = null,
    val isRefreshing: Boolean = false,
    val isApplying: Boolean = false,
    val lastImportSummary: ImportSummary? = null,
) {
    val lastUpdatedLabel: String
        get() = lastReconcileEpochMs?.let { "Updated ${TimeFormatter.formatTimeOfDay(it)}" } ?: "Waiting for first check…"

    val lastNetworkChangeLabel: String
        get() = lastNetworkChangeEpochMs?.let { "Last network change ${TimeFormatter.formatTimeOfDay(it)}" }
            ?: "No network change observed yet"
}
