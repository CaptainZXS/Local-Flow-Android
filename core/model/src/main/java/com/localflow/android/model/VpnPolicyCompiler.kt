package com.localflow.android.model

import java.security.MessageDigest

/**
 * Pure per-application VPN policy compiler.
 *
 * Android's [android.net.VpnService.Builder] accepts either an allowed-application list or a
 * disallowed-application list, never both. This compiler turns LocalFlow's independent app
 * policies into exactly one explicit package list for the active [TunnelScope]:
 *
 * - [TunnelScope.ALL_EXCEPT_WI_FI_ONLY] (wire name kept for bundle compatibility) uses a
 *   **disallowed** list: LocalFlow itself plus every enabled, installed app whose VPN policy is
 *   [VpnPolicy.BYPASS_VPN]. Default and Through-VPN apps are routed through the tunnel.
 * - [TunnelScope.ONLY_THROUGH_VPN] uses an **allowed** list: every enabled, installed app whose
 *   VPN policy is [VpnPolicy.THROUGH_VPN]. LocalFlow itself is never allowed. If the list would
 *   be empty the plan is fatal and must not be established (fail-safe).
 *
 * The compiler never makes transport decisions: [NetworkPolicy] stays independent and is not
 * transformed into a VPN inclusion/exclusion decision.
 */
object VpnPolicyCompiler {
    data class Input(
        val scope: TunnelScope,
        val ownPackageName: String,
        val appRules: List<AppRule>,
        val installedPackages: Set<String>,
    )

    fun compile(input: Input): VpnPolicyPlan {
        val warnings = mutableListOf<String>()
        val missing = mutableListOf<String>()
        val explicit = mutableListOf<String>()
        val tunneled = mutableListOf<String>()
        val bypassed = mutableListOf<String>()
        val defaults = mutableListOf<String>()

        val seenPackages = HashSet<String>()
        val enabledRules = input.appRules.filter { it.enabled }
        for (rule in enabledRules) {
            val packageName = rule.packageName.trim()
            if (packageName.isEmpty()) {
                warnings += "An enabled app policy has an empty package name and was ignored."
                continue
            }
            if (packageName == input.ownPackageName) {
                warnings += "LocalFlow's own package is always excluded from its tunnel; the policy for $packageName was ignored."
                continue
            }
            if (!seenPackages.add(packageName)) {
                warnings += "Duplicate policy for $packageName; only the first record was considered."
                continue
            }
            if (packageName !in input.installedPackages) {
                missing += packageName
                warnings += "Package $packageName is not installed or not visible; it was left out of the interface plan."
                continue
            }
            when (rule.vpnPolicy) {
                VpnPolicy.THROUGH_VPN -> { tunneledGuess(rule.vpnPolicy, tunneled, bypassed, defaults, packageName) }
                VpnPolicy.BYPASS_VPN -> bypassed += packageName
                VpnPolicy.DEFAULT -> defaults += packageName
            }
        }

        val scopeKind: VpnAppScopeKind
        var fatalReason: String? = null
        when (input.scope) {
            TunnelScope.ALL_EXCEPT_WI_FI_ONLY -> {
                scopeKind = VpnAppScopeKind.DISALLOWED
                explicit += input.ownPackageName
                explicit += bypassed
            }
            TunnelScope.ONLY_THROUGH_VPN -> {
                scopeKind = VpnAppScopeKind.ALLOWED
                explicit += tunneled
                if (explicit.isEmpty()) {
                    fatalReason = "Only-Through-VPN scope has no enabled, installed application set to Through VPN. " +
                        "LocalFlow did not establish an empty tunnel; add or enable a Through VPN app or change the tunnel scope."
                }
            }
        }

        // For allowlist scope THROUGH_VPN apps are the only tunneled ones; DEFAULT/BYPASS bypass.
        val effectiveTunneled: List<String>
        val effectiveBypassed: List<String>
        if (scopeKind == VpnAppScopeKind.DISALLOWED) {
            effectiveTunneled = (tunneled + defaults).distinct().sorted()
            effectiveBypassed = bypassed.distinct().sorted()
        } else {
            effectiveTunneled = tunneled.distinct().sorted()
            effectiveBypassed = (bypassed + defaults).distinct().sorted()
        }
        val explicitSorted = explicit.distinct().sorted()
        val missingSorted = missing.distinct().sorted()

        val fingerprint = fingerprint(
            scope = input.scope,
            scopeKind = scopeKind,
            ownPackageName = input.ownPackageName,
            explicitPackages = explicitSorted,
        )

        return VpnPolicyPlan(
            tunnelScope = input.scope,
            scopeKind = scopeKind,
            explicitPackages = explicitSorted,
            tunneledPackages = effectiveTunneled,
            bypassedPackages = effectiveBypassed,
            defaultPackages = defaults.distinct().sorted(),
            missingPackages = missingSorted,
            warnings = warnings,
            fatalReason = fatalReason,
            fingerprint = fingerprint,
        )
    }

    private fun tunneledGuess(
        policy: VpnPolicy,
        tunneled: MutableList<String>,
        bypassed: MutableList<String>,
        defaults: MutableList<String>,
        packageName: String,
    ) {
        when (policy) {
            VpnPolicy.THROUGH_VPN -> tunneled += packageName
            VpnPolicy.BYPASS_VPN -> bypassed += packageName
            VpnPolicy.DEFAULT -> defaults += packageName
        }
    }

    private fun fingerprint(
        scope: TunnelScope,
        scopeKind: VpnAppScopeKind,
        ownPackageName: String,
        explicitPackages: List<String>,
    ): String {
        val material = buildString {
            append(scope.name).append('\n')
            append(scopeKind.name).append('\n')
            append(ownPackageName).append('\n')
            explicitPackages.forEach { append(it).append('\n') }
        }
        val digest = MessageDigest.getInstance("SHA-256").digest(material.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }.take(32)
    }
}
