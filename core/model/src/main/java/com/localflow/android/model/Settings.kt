package com.localflow.android.model

import com.localflow.android.common.Limits

/**
 * Persisted application settings. Only Monitor Mode is supported in this build; LOCALFLOW_VPN is
 * retained for import/forward compatibility and is rejected by the engine.
 */
data class Settings(
    val logLevel: String = "info",
    val notifyOnFailure: Boolean = true,
    val autoRecovery: Boolean = true,
    val foregroundPollSeconds: Int = Limits.DEFAULT_FOREGROUND_POLL_SECONDS,
    val backgroundCheckMinutes: Int = Limits.DEFAULT_BACKGROUND_CHECK_MINUTES,
    val operatingMode: OperatingMode = OperatingMode.MONITOR,
    val tunnelScope: TunnelScope = TunnelScope.ALL_EXCEPT_WI_FI_ONLY,
    val diagnosticTimeoutMs: Int = Limits.DEFAULT_DIAGNOSTIC_TIMEOUT_MS,
    val udpProbeDefaultEnabled: Boolean = false,
) {
    companion object {
        val Defaults = Settings()
    }
}

object SettingsNormalizer {
    data class Result(val settings: Settings, val repairs: List<String>)

    fun normalize(input: Settings): Result {
        val repairs = mutableListOf<String>()
        val logLevel = input.logLevel.trim().lowercase()
            .let { level ->
                when {
                    level in Limits.ALLOWED_LOG_LEVELS -> level
                    level == "warning" -> "warn".also { repairs += "log level 'warning' normalized to 'warn'" }
                    else -> "info".also { repairs += "unknown log level normalized to 'info'" }
                }
            }
        val poll = input.foregroundPollSeconds.coerceIn(
            Limits.MIN_FOREGROUND_POLL_SECONDS,
            Limits.MAX_FOREGROUND_POLL_SECONDS,
        ).also {
            if (it != input.foregroundPollSeconds) repairs += "foreground poll seconds clamped to $it"
        }
        val background = input.backgroundCheckMinutes.let { minutes ->
            if (minutes in Limits.ALLOWED_BACKGROUND_CHECK_MINUTES) minutes
            else {
                repairs += "background check minutes normalized to ${Limits.DEFAULT_BACKGROUND_CHECK_MINUTES}"
                Limits.DEFAULT_BACKGROUND_CHECK_MINUTES
            }
        }
        val timeout = input.diagnosticTimeoutMs.coerceIn(
            Limits.MIN_DIAGNOSTIC_TIMEOUT_MS,
            Limits.MAX_DIAGNOSTIC_TIMEOUT_MS,
        ).also {
            if (it != input.diagnosticTimeoutMs) repairs += "diagnostic timeout clamped to $it ms"
        }
        val normalized = input.copy(
            logLevel = logLevel,
            foregroundPollSeconds = poll,
            backgroundCheckMinutes = background,
            diagnosticTimeoutMs = timeout,
            tunnelScope = TunnelScope.ALL_EXCEPT_WI_FI_ONLY,
        )
        if (input.tunnelScope != TunnelScope.ALL_EXCEPT_WI_FI_ONLY) {
            repairs += "tunnel scope '${input.tunnelScope}' is not available in this build; using ALL_EXCEPT_WI_FI_ONLY"
        }
        return Result(normalized, repairs)
    }

    /**
     * Import normalization additionally forces Monitor Mode because LocalFlow VPN Mode is unavailable.
     * Returns the normalized settings plus a warning when the bundle requested VPN mode.
     */
    fun normalizeForImport(input: Settings): Result {
        val base = normalize(input)
        if (base.settings.operatingMode != OperatingMode.MONITOR) {
            return base.copy(
                settings = base.settings.copy(operatingMode = OperatingMode.MONITOR),
                repairs = base.repairs + "operating mode '${input.operatingMode}' is not available in this build; normalized to MONITOR",
            )
        }
        return base
    }
}
