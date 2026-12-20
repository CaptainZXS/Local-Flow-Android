package com.localflow.android.model

/** Immutable persisted IP-rule definition. Runtime status is never stored. */
data class IpRule(
    val id: String,
    val name: String,
    val ip: String,
    val port: Int? = null,
    val policy: IpPolicy = IpPolicy.BYPASS_VPN,
    val description: String = "",
    val enabled: Boolean = true,
    val createdAtEpochMs: Long,
    val updatedAtEpochMs: Long,
)

data class IpRuleDraft(
    val name: String = "",
    val ip: String = "",
    val port: Int? = null,
    val policy: IpPolicy = IpPolicy.BYPASS_VPN,
    val description: String = "",
)

data class PackageBaseline(
    val versionCode: Long,
    val versionName: String? = null,
    val lastUpdateTime: Long? = null,
)

/**
 * Immutable persisted app-policy definition. The network and VPN dimensions are independent and
 * are always stored together. Runtime execution status and verification results are never stored
 * here; they are derived at evaluation time by [AppPolicyEvaluator].
 */
data class AppRule(
    val id: String,
    val name: String,
    val packageName: String,
    val networkPolicy: NetworkPolicy = NetworkPolicy.SYSTEM_DEFAULT,
    val vpnPolicy: VpnPolicy = VpnPolicy.DEFAULT,
    val description: String = "",
    val enabled: Boolean = true,
    val baseline: PackageBaseline? = null,
    val createdAtEpochMs: Long,
    val updatedAtEpochMs: Long,
) {
    val selection: AppPolicySelection get() = AppPolicySelection(networkPolicy, vpnPolicy)
}

data class InstalledApp(
    val packageName: String,
    val label: String,
    val versionName: String? = null,
    val versionCode: Long? = null,
    val lastUpdateTime: Long? = null,
    val isSystemApp: Boolean = false,
    val isLaunchable: Boolean = true,
) {
    fun toBaseline(): PackageBaseline = PackageBaseline(
        versionCode = versionCode ?: 0L,
        versionName = versionName,
        lastUpdateTime = lastUpdateTime,
    )
}

data class CatalogSnapshot(
    val entries: List<InstalledApp> = emptyList(),
    val refreshedAtEpochMs: Long? = null,
    val isLoading: Boolean = false,
    val visibilityMode: String = "launcher_query",
    val warnings: List<String> = emptyList(),
    val lastError: String? = null,
) {
    fun byPackage(): Map<String, InstalledApp> = entries.associateBy { it.packageName }
    fun find(packageName: String): InstalledApp? = entries.firstOrNull { it.packageName == packageName }
}

data class CatalogSummary(
    val visibleCount: Int,
    val launchableCount: Int,
    val systemCount: Int,
    val warnings: List<String> = emptyList(),
)

data class PackageInspection(
    val installed: InstalledApp?,
    val baseline: PackageBaseline?,
    val state: PackageState,
    val message: String,
)
