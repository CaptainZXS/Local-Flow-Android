package com.localflow.android.data.bundle

import com.localflow.android.common.EngineResult
import com.localflow.android.common.IpV4
import com.localflow.android.common.Limits
import com.localflow.android.common.LocalFlowError
import com.localflow.android.common.PackageNames
import com.localflow.android.common.RuleIds
import com.localflow.android.common.TextSanitizer
import com.localflow.android.common.TimeFormatter
import com.localflow.android.model.AppRule
import com.localflow.android.model.IpPolicy
import com.localflow.android.model.IpRule
import com.localflow.android.model.LegacyAppPolicyMapping
import com.localflow.android.model.NetworkPolicy
import com.localflow.android.model.OperatingMode
import com.localflow.android.model.PackageBaseline
import com.localflow.android.model.Settings
import com.localflow.android.model.SettingsNormalizer
import com.localflow.android.model.TunnelScope
import com.localflow.android.model.VpnPolicy
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.Locale

@Serializable
data class BundleSettingsDto(
    val startWithWindows: Boolean = false,
    val startMinimized: Boolean = false,
    val monitorInBackground: Boolean = false,
    val autoRecovery: Boolean = true,
    val logLevel: String = "info",
    val pollSeconds: Int = Limits.DEFAULT_FOREGROUND_POLL_SECONDS,
    val notifyOnFailure: Boolean = true,
    val operatingMode: String? = null,
    val tunnelScope: String? = null,
    val backgroundCheckMinutes: Int = Limits.DEFAULT_BACKGROUND_CHECK_MINUTES,
    val diagnosticTimeoutMs: Int? = null,
    val udpProbeDefaultEnabled: Boolean? = null,
) {
    companion object {
        fun fromDomain(settings: Settings): BundleSettingsDto = BundleSettingsDto(
            startWithWindows = false,
            startMinimized = false,
            monitorInBackground = false,
            autoRecovery = settings.autoRecovery,
            logLevel = settings.logLevel,
            pollSeconds = settings.foregroundPollSeconds,
            notifyOnFailure = settings.notifyOnFailure,
            operatingMode = settings.operatingMode.name,
            tunnelScope = settings.tunnelScope.name,
            backgroundCheckMinutes = settings.backgroundCheckMinutes,
            diagnosticTimeoutMs = settings.diagnosticTimeoutMs,
            udpProbeDefaultEnabled = settings.udpProbeDefaultEnabled,
        )
    }
}

@Serializable
data class ConfigDto(
    val version: Int = 1,
    val settings: BundleSettingsDto = BundleSettingsDto(),
)

@Serializable
data class IpRuleDto(
    val id: String? = null,
    val name: String? = null,
    val ip: String? = null,
    val port: Int? = null,
    val policy: String? = null,
    val description: String? = null,
    val enabled: Boolean? = null,
    val createdAt: String? = null,
    val updatedAt: String? = null,
)

@Serializable
data class PackageBaselineDto(
    val versionCode: Long? = null,
    val versionName: String? = null,
    val lastUpdateTime: Long? = null,
)

@Serializable
data class AppRuleDto(
    val id: String? = null,
    val name: String? = null,
    val packageName: String? = null,
    val path: String? = null,
    /** Legacy combined policy, kept for Windows interop. Android prefers the two fields below. */
    val policy: String? = null,
    val networkPolicy: String? = null,
    val vpnPolicy: String? = null,
    val description: String? = null,
    val enabled: Boolean? = null,
    val fileSize: Long? = null,
    val fileModTime: Long? = null,
    val baseline: PackageBaselineDto? = null,
    val createdAt: String? = null,
    val updatedAt: String? = null,
)

@Serializable
data class BundleDto(
    val app: String = "LocalFlow",
    val version: Int = 1,
    val exportedAt: String? = null,
    val config: ConfigDto = ConfigDto(),
    val rules: List<IpRuleDto> = emptyList(),
    val appRules: List<AppRuleDto> = emptyList(),
)

data class DecodedBundle(
    val settings: Settings,
    val ipRules: List<IpRule>,
    val appRules: List<AppRule>,
    val skippedIpRules: Int,
    val skippedAppRules: Int,
    val skippedWindowsAppRules: Int,
    val truncatedAppRules: Int,
    val repairs: List<String>,
    val warnings: List<String>,
)

/**
 * LocalFlow configuration bundle codec (schema version 1). Shared with the Windows product where
 * practical: `app`, `version`, `exportedAt`, `config.settings` (Windows-known keys plus Android keys),
 * `rules`, `appRules`. Windows app rules (executable `path` without `packageName`) are skipped with
 * an explicit count; no fake package names or paths are invented. Runtime status, logs, diagnostic
 * history, and secrets are never encoded.
 */
@OptIn(ExperimentalSerializationApi::class)
object BundleCodec {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = true
        explicitNulls = false
    }

    fun encode(
        settings: Settings,
        ipRules: List<IpRule>,
        appRules: List<AppRule>,
        exportedAtMs: Long = System.currentTimeMillis(),
    ): String {
        val bundle = BundleDto(
            app = "LocalFlow",
            version = 1,
            exportedAt = TimeFormatter.toIso(exportedAtMs),
            config = ConfigDto(
                version = 1,
                settings = BundleSettingsDto.fromDomain(settings.copy(operatingMode = OperatingMode.MONITOR)),
            ),
            rules = ipRules.map { rule ->
                IpRuleDto(
                    id = rule.id,
                    name = rule.name,
                    ip = rule.ip,
                    port = rule.port,
                    policy = rule.policy.name,
                    description = rule.description,
                    enabled = rule.enabled,
                    createdAt = TimeFormatter.toIso(rule.createdAtEpochMs),
                    updatedAt = TimeFormatter.toIso(rule.updatedAtEpochMs),
                )
            },
            appRules = appRules.map { rule ->
                AppRuleDto(
                    id = rule.id,
                    name = rule.name,
                    packageName = rule.packageName,
                    policy = LegacyAppPolicyMapping.toLegacyProjection(rule.networkPolicy, rule.vpnPolicy),
                    networkPolicy = rule.networkPolicy.name,
                    vpnPolicy = rule.vpnPolicy.name,
                    description = rule.description,
                    enabled = rule.enabled,
                    baseline = rule.baseline?.let { baseline ->
                        PackageBaselineDto(
                            versionCode = baseline.versionCode,
                            versionName = baseline.versionName,
                            lastUpdateTime = baseline.lastUpdateTime,
                        )
                    },
                    createdAt = TimeFormatter.toIso(rule.createdAtEpochMs),
                    updatedAt = TimeFormatter.toIso(rule.updatedAtEpochMs),
                )
            },
        )
        return json.encodeToString(bundle)
    }

    fun decodeString(text: String, nowMs: Long = System.currentTimeMillis()): EngineResult<DecodedBundle> {
        val bytes = text.toByteArray(Charsets.UTF_8)
        if (bytes.size > Limits.MAX_IMPORT_BYTES) {
            return EngineResult.Failure(
                LocalFlowError.Validation(
                    "The selected file is larger than ${Limits.MAX_IMPORT_BYTES / (1024 * 1024)} MiB. Choose a smaller LocalFlow bundle.",
                    field = "file",
                ),
            )
        }
        return decode(bytes, nowMs)
    }

    fun decode(bytes: ByteArray, nowMs: Long = System.currentTimeMillis()): EngineResult<DecodedBundle> {
        if (bytes.size > Limits.MAX_IMPORT_BYTES) {
            return EngineResult.Failure(
                LocalFlowError.Validation(
                    "The selected file is larger than ${Limits.MAX_IMPORT_BYTES / (1024 * 1024)} MiB. Choose a smaller LocalFlow bundle.",
                    field = "file",
                ),
            )
        }
        val bundle = try {
            json.decodeFromString<BundleDto>(String(bytes, Charsets.UTF_8))
        } catch (error: SerializationException) {
            return EngineResult.Failure(
                LocalFlowError.Validation(
                    "The selected file is not a valid LocalFlow configuration bundle.",
                    field = "file",
                    debugDetail = error.message?.take(200),
                ),
            )
        } catch (error: IllegalArgumentException) {
            return EngineResult.Failure(
                LocalFlowError.Validation(
                    "The selected file is not a valid LocalFlow configuration bundle.",
                    field = "file",
                    debugDetail = error.message?.take(200),
                ),
            )
        }
        val app = bundle.app.trim()
        if (app.isNotEmpty() && app != "LocalFlow") {
            return EngineResult.Failure(
                LocalFlowError.Validation(
                    "This file was not created by LocalFlow (app field: \"${app.take(40)}\").",
                    field = "app",
                ),
            )
        }
        if (bundle.version != 1) {
            return EngineResult.Failure(
                LocalFlowError.Validation(
                    "Unsupported LocalFlow configuration schema version ${bundle.version}. This build supports version 1.",
                    field = "version",
                ),
            )
        }
        if (bundle.config.version != 1) {
            return EngineResult.Failure(
                LocalFlowError.Validation(
                    "Unsupported LocalFlow config schema version ${bundle.config.version}. This build supports version 1.",
                    field = "config.version",
                ),
            )
        }
        if (bundle.rules.size > Limits.MAX_RAW_BUNDLE_IP_RULES) {
            return EngineResult.Failure(
                LocalFlowError.Validation(
                    "The bundle contains ${bundle.rules.size} IP rules; the maximum is ${Limits.MAX_RAW_BUNDLE_IP_RULES}.",
                    field = "rules",
                ),
            )
        }
        if (bundle.appRules.size > Limits.MAX_RAW_BUNDLE_APP_RULES) {
            return EngineResult.Failure(
                LocalFlowError.Validation(
                    "The bundle contains ${bundle.appRules.size} app policies; the maximum is ${Limits.MAX_RAW_BUNDLE_APP_RULES}.",
                    field = "appRules",
                ),
            )
        }

        val notes = RepairNotes()
        val warnings = mutableListOf<String>()
        val settings = decodeSettings(bundle.config.settings, notes, warnings)
        val ipRules = decodeIpRules(bundle.rules, nowMs, notes)
        val appDecode = decodeAppRules(bundle.appRules, nowMs, notes)

        return EngineResult.Success(
            DecodedBundle(
                settings = settings,
                ipRules = ipRules.rules,
                appRules = appDecode.rules,
                skippedIpRules = ipRules.skipped,
                skippedAppRules = appDecode.skippedInvalid,
                skippedWindowsAppRules = appDecode.skippedWindows,
                truncatedAppRules = appDecode.truncated,
                repairs = notes.formatted(),
                warnings = warnings,
            ),
        )
    }

    private fun decodeSettings(
        dto: BundleSettingsDto,
        notes: RepairNotes,
        warnings: MutableList<String>,
    ): Settings {
        val rawMode = dto.operatingMode?.trim()?.uppercase(Locale.US)
        val mode = when (rawMode) {
            null, "", "MONITOR" -> OperatingMode.MONITOR
            "LOCALFLOW_VPN" -> OperatingMode.LOCALFLOW_VPN
            else -> {
                notes.add("unknown operating mode normalized to MONITOR")
                OperatingMode.MONITOR
            }
        }
        val rawScope = dto.tunnelScope?.trim()?.uppercase(Locale.US)
        val scope = when (rawScope) {
            null, "", "ALL_EXCEPT_WI_FI_ONLY" -> TunnelScope.ALL_EXCEPT_WI_FI_ONLY
            "ONLY_THROUGH_VPN" -> TunnelScope.ONLY_THROUGH_VPN
            else -> {
                notes.add("unknown tunnel scope normalized to ALL_EXCEPT_WI_FI_ONLY")
                TunnelScope.ALL_EXCEPT_WI_FI_ONLY
            }
        }
        if (dto.startWithWindows || dto.startMinimized || dto.monitorInBackground) {
            warnings += "Windows-only startup/background-tray settings were ignored on Android."
        }
        val rawSettings = Settings(
            logLevel = dto.logLevel,
            notifyOnFailure = dto.notifyOnFailure,
            autoRecovery = dto.autoRecovery,
            foregroundPollSeconds = dto.pollSeconds,
            backgroundCheckMinutes = dto.backgroundCheckMinutes,
            operatingMode = mode,
            tunnelScope = scope,
            diagnosticTimeoutMs = dto.diagnosticTimeoutMs ?: Limits.DEFAULT_DIAGNOSTIC_TIMEOUT_MS,
            udpProbeDefaultEnabled = dto.udpProbeDefaultEnabled ?: false,
        )
        val normalized = SettingsNormalizer.normalizeForImport(rawSettings)
        normalized.repairs.forEach { notes.add(it) }
        return normalized.settings
    }

    private data class DecodedIpRules(val rules: List<IpRule>, val skipped: Int)

    private fun decodeIpRules(
        rawRules: List<IpRuleDto>,
        nowMs: Long,
        notes: RepairNotes,
    ): DecodedIpRules {
        val result = mutableListOf<IpRule>()
        val seenIps = mutableSetOf<String>()
        val seenIds = mutableSetOf<String>()
        var skipped = 0
        rawRules.forEach { dto ->
            val ip = IpV4.normalizeOrNull(dto.ip)
            if (ip == null) {
                skipped++
                return@forEach
            }
            if (!seenIps.add(ip)) {
                skipped++
                return@forEach
            }
            val policy = when (dto.policy?.trim()?.uppercase(Locale.US)) {
                "THROUGH_VPN" -> IpPolicy.THROUGH_VPN
                null, "", "BYPASS_VPN" -> IpPolicy.BYPASS_VPN
                else -> {
                    notes.add("unknown IP-rule policy normalized to BYPASS_VPN")
                    IpPolicy.BYPASS_VPN
                }
            }
            val port = when {
                dto.port == null || dto.port == 0 -> null
                dto.port in 1..65535 -> dto.port
                else -> {
                    notes.add("out-of-range IP-rule port cleared")
                    null
                }
            }
            val id = dto.id?.trim()?.takeIf { RuleIds.isValidShape(it) && seenIds.add(it) }
                ?: RuleIds.newId().also {
                    seenIds.add(it)
                    notes.add("missing or duplicate IP-rule ID regenerated")
                }
            val created = TimeFormatter.parseIsoToMillis(dto.createdAt)
            val updated = TimeFormatter.parseIsoToMillis(dto.updatedAt)
            if (created == null && !dto.createdAt.isNullOrBlank()) notes.add("malformed IP-rule timestamp replaced with import time")
            if (updated == null && !dto.updatedAt.isNullOrBlank()) notes.add("malformed IP-rule timestamp replaced with import time")
            val createdAt = created ?: nowMs
            val updatedAt = updated ?: createdAt
            result += IpRule(
                id = id,
                name = TextSanitizer.cleanName(dto.name, ip),
                ip = ip,
                port = port,
                policy = policy,
                description = TextSanitizer.cleanDescription(dto.description),
                enabled = dto.enabled ?: true,
                createdAtEpochMs = createdAt,
                updatedAtEpochMs = updatedAt,
            )
        }
        return DecodedIpRules(result, skipped)
    }

    private data class DecodedAppRules(
        val rules: List<AppRule>,
        val skippedInvalid: Int,
        val skippedWindows: Int,
        val truncated: Int,
    )

    private fun decodeAppRules(
        rawRules: List<AppRuleDto>,
        nowMs: Long,
        notes: RepairNotes,
    ): DecodedAppRules {
        val result = mutableListOf<AppRule>()
        val seenPackages = mutableSetOf<String>()
        val seenIds = mutableSetOf<String>()
        var skippedInvalid = 0
        var skippedWindows = 0
        var truncated = 0
        rawRules.forEach { dto ->
            val packageName = dto.packageName?.trim().orEmpty()
            if (packageName.isEmpty()) {
                if (!dto.path.isNullOrBlank()) skippedWindows++ else skippedInvalid++
                return@forEach
            }
            if (!PackageNames.isValid(packageName)) {
                skippedInvalid++
                return@forEach
            }
            if (result.size >= Limits.MAX_APP_RULE_COUNT) {
                truncated++
                return@forEach
            }
            if (!seenPackages.add(packageName)) {
                skippedInvalid++
                return@forEach
            }
            val legacy = LegacyAppPolicyMapping.fromLegacy(dto.policy)
            val parsedNetwork = NetworkPolicy.fromWire(dto.networkPolicy)
            val parsedVpn = VpnPolicy.fromWire(dto.vpnPolicy)
            if (dto.networkPolicy != null && parsedNetwork == null) {
                notes.add("unknown app network policy normalized to SYSTEM_DEFAULT")
            }
            if (dto.vpnPolicy != null && parsedVpn == null) {
                notes.add("unknown app VPN policy normalized to DEFAULT")
            }
            if ((dto.networkPolicy == null) != (dto.vpnPolicy == null)) {
                notes.add("incomplete app policy dimensions completed from the legacy policy")
            }
            val networkPolicy = parsedNetwork ?: legacy.network
            val vpnPolicy = parsedVpn ?: legacy.vpn
            val baseline = dto.baseline?.let { raw ->
                val versionCode = raw.versionCode
                if (versionCode == null || versionCode < 0) {
                    notes.add("incomplete app baseline omitted")
                    null
                } else {
                    PackageBaseline(
                        versionCode = versionCode,
                        versionName = raw.versionName?.trim()?.takeIf { it.isNotEmpty() },
                        lastUpdateTime = raw.lastUpdateTime?.takeIf { it > 0 },
                    )
                }
            }
            val id = dto.id?.trim()?.takeIf { RuleIds.isValidShape(it) && seenIds.add(it) }
                ?: RuleIds.newId().also {
                    seenIds.add(it)
                    notes.add("missing or duplicate app-policy ID regenerated")
                }
            val created = TimeFormatter.parseIsoToMillis(dto.createdAt)
            val updated = TimeFormatter.parseIsoToMillis(dto.updatedAt)
            if (created == null && !dto.createdAt.isNullOrBlank()) notes.add("malformed app-policy timestamp replaced with import time")
            if (updated == null && !dto.updatedAt.isNullOrBlank()) notes.add("malformed app-policy timestamp replaced with import time")
            val createdAt = created ?: nowMs
            val updatedAt = updated ?: createdAt
            result += AppRule(
                id = id,
                name = TextSanitizer.cleanName(dto.name, packageName),
                packageName = packageName,
                networkPolicy = networkPolicy,
                vpnPolicy = vpnPolicy,
                description = TextSanitizer.cleanDescription(dto.description),
                enabled = dto.enabled ?: true,
                baseline = baseline,
                createdAtEpochMs = createdAt,
                updatedAtEpochMs = updatedAt,
            )
        }
        return DecodedAppRules(result, skippedInvalid, skippedWindows, truncated)
    }

    private class RepairNotes {
        private val counts = LinkedHashMap<String, Int>()

        fun add(message: String) {
            counts[message] = (counts[message] ?: 0) + 1
        }

        fun formatted(): List<String> = counts.entries.map { (message, count) ->
            if (count > 1) "$message (×$count)" else message
        }.toList()
    }
}
