package com.localflow.android.model

import com.localflow.android.common.IpV4
import com.localflow.android.common.TimeFormatter

object BaselineInspector {
    fun inspect(rule: AppRule, installed: InstalledApp?): PackageInspection {
        if (installed == null) {
            return PackageInspection(
                installed = null,
                baseline = rule.baseline,
                state = PackageState.MISSING,
                message = "The managed package is not installed or is not visible under Android package visibility rules.",
            )
        }
        val baseline = rule.baseline
        if (baseline == null) {
            return PackageInspection(
                installed = installed,
                baseline = null,
                state = PackageState.CHANGED,
                message = "No approved package baseline is recorded. Review and approve the current version.",
            )
        }
        val versionChanged = baseline.versionCode != (installed.versionCode ?: -1L)
        val updateChanged = baseline.lastUpdateTime != null &&
            installed.lastUpdateTime != null &&
            baseline.lastUpdateTime != installed.lastUpdateTime
        val nameChanged = baseline.versionName != null &&
            installed.versionName != null &&
            baseline.versionName != installed.versionName
        return if (versionChanged || updateChanged || nameChanged) {
            PackageInspection(
                installed = installed,
                baseline = baseline,
                state = PackageState.CHANGED,
                message = "The installed package differs from the approved baseline " +
                    "(${baseline.versionName ?: "?"} / ${baseline.versionCode}). Review and approve the current version.",
            )
        } else {
            PackageInspection(
                installed = installed,
                baseline = baseline,
                state = PackageState.OK,
                message = "Approved baseline matches the installed package version.",
            )
        }
    }
}

object StatusClassifier {
    private const val MONITOR_IP_DETAIL =
        "Monitor Mode: this rule is saved as a monitoring target. Android cannot enforce a direct route through a third-party VPN."
    private const val PLANNED_IP_DETAIL =
        "THROUGH_VPN is a reserved policy. The rule is stored and shown as PLANNED; LocalFlow does not modify routes or a tunnel for it."
    private const val VPN_UNAVAILABLE_IP_DETAIL =
        "LocalFlow VPN Mode is not available in this build. The rule is stored only; no route or tunnel is configured."
    private const val MONITOR_APP_DETAIL =
        "App policies are configured but not enforced in Monitor Mode. Android cannot force an application outside a third-party VPN."
    private const val VPN_UNAVAILABLE_APP_DETAIL =
        "LocalFlow VPN Mode is not available in this build. The policy is stored but not enforced."
    private const val MONITOR_ENFORCEMENT = "Not enforced · Monitor Mode"
    private const val DISABLED_ENFORCEMENT = "Not applicable · rule disabled"

    fun classifyIpRule(
        rule: IpRule,
        mode: OperatingMode,
        latestDiagnostic: DiagnosticReport? = null,
    ): IpRuleEvaluation {
        val invalid = !IpV4.isValid(rule.ip)
        val lastDiagnosticSummary = diagnosticSummary(latestDiagnostic)
        val lastVerified = latestDiagnostic
            ?.takeIf { it.outcome == DiagnosticOutcome.CONNECTIVITY_VERIFIED }
            ?.checkedAtEpochMs
        return when {
            invalid -> IpRuleEvaluation(
                status = RuleStatus.BLOCKED_OR_FAILED,
                detail = "The saved address is not a valid IPv4 unicast address. Edit or remove this rule.",
                enforcementLabel = "Not applicable · invalid address",
                networkLabel = "Not enforced",
                nextHopLabel = "Not controlled on Android",
                lastDiagnosticSummary = lastDiagnosticSummary,
                lastVerifiedEpochMs = lastVerified,
            )
            !rule.enabled -> IpRuleEvaluation(
                status = RuleStatus.DISABLED,
                detail = "This rule is disabled. Its address is stored but not monitored.",
                enforcementLabel = DISABLED_ENFORCEMENT,
                networkLabel = "—",
                nextHopLabel = "—",
                lastDiagnosticSummary = lastDiagnosticSummary,
                lastVerifiedEpochMs = lastVerified,
            )
            rule.policy == IpPolicy.THROUGH_VPN -> IpRuleEvaluation(
                status = RuleStatus.PLANNED,
                detail = PLANNED_IP_DETAIL,
                enforcementLabel = "Not enforced · reserved policy",
                networkLabel = "Not enforced",
                nextHopLabel = "Not controlled on Android",
                lastDiagnosticSummary = lastDiagnosticSummary,
                lastVerifiedEpochMs = lastVerified,
            )
            mode == OperatingMode.MONITOR -> IpRuleEvaluation(
                status = RuleStatus.CONFIGURED,
                detail = MONITOR_IP_DETAIL,
                enforcementLabel = MONITOR_ENFORCEMENT,
                networkLabel = "Not enforced",
                nextHopLabel = "Not controlled on Android",
                lastDiagnosticSummary = lastDiagnosticSummary,
                lastVerifiedEpochMs = lastVerified,
            )
            else -> IpRuleEvaluation(
                status = RuleStatus.CONFIGURED,
                detail = VPN_UNAVAILABLE_IP_DETAIL,
                enforcementLabel = "Unavailable · LocalFlow VPN Mode not in this build",
                networkLabel = "Not enforced",
                nextHopLabel = "Not controlled on Android",
                lastDiagnosticSummary = lastDiagnosticSummary,
                lastVerifiedEpochMs = lastVerified,
            )
        }
    }

    fun classifyAppRule(
        rule: AppRule,
        mode: OperatingMode,
        inspection: PackageInspection,
    ): AppRuleEvaluation {
        val (status, detail) = when {
            !rule.enabled -> RuleStatus.DISABLED to "Policy disabled. Monitor Mode does not enforce per-app routing."
            inspection.state == PackageState.MISSING -> RuleStatus.BLOCKED_OR_FAILED to
                "The managed package is not installed or is not visible under Android package visibility rules. Reinstall it or remove the policy."
            inspection.state == PackageState.CHANGED -> RuleStatus.CONFIGURED to
                "The installed package changed since the baseline was approved. Review and approve the current version. " +
                "Monitor Mode saves this policy only; it does not enforce app routing."
            mode == OperatingMode.MONITOR -> RuleStatus.CONFIGURED to MONITOR_APP_DETAIL
            else -> RuleStatus.CONFIGURED to VPN_UNAVAILABLE_APP_DETAIL
        }
        val enforcement = when {
            !rule.enabled -> "Not applicable · policy disabled"
            inspection.state == PackageState.MISSING -> "Not enforced · package unavailable"
            mode == OperatingMode.MONITOR -> MONITOR_ENFORCEMENT
            else -> "Unavailable · LocalFlow VPN Mode not in this build"
        }
        return AppRuleEvaluation(
            status = status,
            detail = detail,
            enforcementLabel = enforcement,
            packageState = inspection.state,
            inspection = inspection,
        )
    }

    fun summarizeIp(views: List<IpRuleView>): IpSummary {
        val failing = views.count { it.evaluation.status == RuleStatus.BLOCKED_OR_FAILED }
        val configured = views.count { it.rule.enabled && it.evaluation.status == RuleStatus.CONFIGURED }
        val planned = views.count { it.rule.enabled && it.evaluation.status == RuleStatus.PLANNED }
        val disabled = views.count { !it.rule.enabled }
        val working = views.count {
            it.rule.enabled && it.evaluation.status in setOf(
                RuleStatus.ROUTE_APPLIED, RuleStatus.ROUTE_VERIFIED, RuleStatus.CONNECTIVITY_VERIFIED,
            )
        }
        return IpSummary(
            total = views.size,
            configured = configured,
            planned = planned,
            disabled = disabled,
            failing = failing,
            working = working,
        )
    }

    fun summarizeApps(views: List<AppRuleView>): AppSummary {
        val enabled = views.filter { it.rule.enabled }
        return AppSummary(
            total = views.size,
            throughVpn = enabled.count { it.rule.policy == AppPolicy.THROUGH_VPN },
            wifiOnly = enabled.count { it.rule.policy == AppPolicy.WI_FI_ONLY },
            defaultPolicy = enabled.count { it.rule.policy == AppPolicy.DEFAULT },
            disabled = views.count { !it.rule.enabled },
            failures = views.count { it.evaluation.status == RuleStatus.BLOCKED_OR_FAILED },
            needsReview = enabled.count { it.evaluation.packageState == PackageState.CHANGED },
            missing = enabled.count { it.evaluation.packageState == PackageState.MISSING },
        )
    }

    fun diagnosticSummary(report: DiagnosticReport?): String? {
        if (report == null) return null
        val endpoint = report.endpointLabel
        val time = TimeFormatter.formatTimeOfDay(report.checkedAtEpochMs)
        return when {
            report.port == null -> "Last diagnostic $time: no TCP port configured · ${report.outcome.wire}"
            report.tcp?.success == true -> "TCP $endpoint connected in ${report.tcp.durationMs ?: 0} ms · ${report.outcome.wire}"
            report.failureKind != null -> "TCP $endpoint failed — ${report.failureKind.token} · ${report.outcome.wire}"
            else -> "Last diagnostic $time · ${report.outcome.wire}"
        }
    }
}

object FailureFingerprint {
    fun compute(view: EngineView): String {
        val parts = buildList {
            view.ipRuleViews.forEach { ruleView ->
                if (ruleView.evaluation.status == RuleStatus.BLOCKED_OR_FAILED) {
                    add("ip:${ruleView.rule.id}:${ruleView.rule.ip}:${ruleView.evaluation.status.wire}")
                }
            }
            view.appRuleViews.forEach { ruleView ->
                if (ruleView.rule.enabled &&
                    (ruleView.evaluation.status == RuleStatus.BLOCKED_OR_FAILED ||
                        ruleView.evaluation.packageState != PackageState.OK)
                ) {
                    add(
                        "app:${ruleView.rule.id}:${ruleView.rule.packageName}:" +
                            "${ruleView.evaluation.status.wire}:${ruleView.evaluation.packageState.name}",
                    )
                }
            }
        }
        return parts.sorted().joinToString("|")
    }
}

object AlertDecider {
    fun shouldNotify(previousFingerprint: String?, currentFingerprint: String, notifyOnFailure: Boolean): Boolean =
        notifyOnFailure && currentFingerprint.isNotEmpty() && currentFingerprint != previousFingerprint
}
