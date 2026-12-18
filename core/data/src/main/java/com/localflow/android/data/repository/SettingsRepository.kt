package com.localflow.android.data.repository

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.localflow.android.common.Limits
import com.localflow.android.model.OperatingMode
import com.localflow.android.model.Settings
import com.localflow.android.model.SettingsNormalizer
import com.localflow.android.model.TunnelScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class SettingsRepository @Inject constructor(
    private val dataStore: DataStore<Preferences>,
) {
    private object Keys {
        val LOG_LEVEL = stringPreferencesKey("log_level")
        val NOTIFY_ON_FAILURE = booleanPreferencesKey("notify_on_failure")
        val AUTO_RECOVERY = booleanPreferencesKey("auto_recovery")
        val FOREGROUND_POLL_SECONDS = intPreferencesKey("foreground_poll_seconds")
        val BACKGROUND_CHECK_MINUTES = intPreferencesKey("background_check_minutes")
        val OPERATING_MODE = stringPreferencesKey("operating_mode")
        val TUNNEL_SCOPE = stringPreferencesKey("tunnel_scope")
        val DIAGNOSTIC_TIMEOUT_MS = intPreferencesKey("diagnostic_timeout_ms")
        val UDP_PROBE_DEFAULT_ENABLED = booleanPreferencesKey("udp_probe_default_enabled")
        val LAST_NOTIFIED_FP = stringPreferencesKey("last_notified_failure_fingerprint")
    }

    val settings: Flow<Settings> = dataStore.data
        .catch { error ->
            if (error is IOException) emit(emptyPreferences()) else throw error
        }
        .map(::parsePreferences)

    val lastNotifiedFingerprint: Flow<String?> = dataStore.data
        .catch { error ->
            if (error is IOException) emit(emptyPreferences()) else throw error
        }
        .map { it[Keys.LAST_NOTIFIED_FP] }

    suspend fun current(): Settings = settings.first()

    suspend fun update(transform: (Settings) -> Settings): Settings {
        var saved: Settings? = null
        dataStore.edit { prefs ->
            val current = parsePreferences(prefs)
            val normalized = SettingsNormalizer.normalize(transform(current)).settings
            writePreferences(prefs, normalized)
            saved = normalized
        }
        return saved ?: current()
    }

    suspend fun replaceAll(settings: Settings): Settings {
        val normalized = SettingsNormalizer.normalize(settings).settings
        dataStore.edit { prefs -> writePreferences(prefs, normalized) }
        return normalized
    }

    suspend fun getLastNotifiedFingerprint(): String? = lastNotifiedFingerprint.first()

    suspend fun setLastNotifiedFingerprint(fingerprint: String) {
        dataStore.edit { prefs -> prefs[Keys.LAST_NOTIFIED_FP] = fingerprint }
    }

    private fun parsePreferences(prefs: Preferences): Settings {
        val defaults = Settings.Defaults
        val rawMode = prefs[Keys.OPERATING_MODE]?.trim()?.uppercase()
        // LocalFlow VPN Mode is unavailable in this build; never restore it from storage.
        val mode = when (rawMode) {
            "LOCALFLOW_VPN" -> OperatingMode.MONITOR
            else -> OperatingMode.fromWire(rawMode) ?: OperatingMode.MONITOR
        }
        val rawScope = prefs[Keys.TUNNEL_SCOPE]?.trim()?.uppercase()
        val scope = TunnelScope.entries.firstOrNull { it.name == rawScope && it == TunnelScope.ALL_EXCEPT_WI_FI_ONLY }
            ?: TunnelScope.ALL_EXCEPT_WI_FI_ONLY
        val raw = Settings(
            logLevel = prefs[Keys.LOG_LEVEL] ?: defaults.logLevel,
            notifyOnFailure = prefs[Keys.NOTIFY_ON_FAILURE] ?: defaults.notifyOnFailure,
            autoRecovery = prefs[Keys.AUTO_RECOVERY] ?: defaults.autoRecovery,
            foregroundPollSeconds = prefs[Keys.FOREGROUND_POLL_SECONDS] ?: defaults.foregroundPollSeconds,
            backgroundCheckMinutes = prefs[Keys.BACKGROUND_CHECK_MINUTES] ?: defaults.backgroundCheckMinutes,
            operatingMode = mode,
            tunnelScope = scope,
            diagnosticTimeoutMs = prefs[Keys.DIAGNOSTIC_TIMEOUT_MS] ?: defaults.diagnosticTimeoutMs,
            udpProbeDefaultEnabled = prefs[Keys.UDP_PROBE_DEFAULT_ENABLED] ?: defaults.udpProbeDefaultEnabled,
        )
        return SettingsNormalizer.normalize(raw).settings.copy(operatingMode = OperatingMode.MONITOR)
    }

    private fun writePreferences(prefs: MutablePreferences, settings: Settings) {
        prefs[Keys.LOG_LEVEL] = settings.logLevel
        prefs[Keys.NOTIFY_ON_FAILURE] = settings.notifyOnFailure
        prefs[Keys.AUTO_RECOVERY] = settings.autoRecovery
        prefs[Keys.FOREGROUND_POLL_SECONDS] = settings.foregroundPollSeconds
        prefs[Keys.BACKGROUND_CHECK_MINUTES] = settings.backgroundCheckMinutes
        prefs[Keys.OPERATING_MODE] = OperatingMode.MONITOR.name
        prefs[Keys.TUNNEL_SCOPE] = TunnelScope.ALL_EXCEPT_WI_FI_ONLY.name
        prefs[Keys.DIAGNOSTIC_TIMEOUT_MS] = settings.diagnosticTimeoutMs.coerceIn(
            Limits.MIN_DIAGNOSTIC_TIMEOUT_MS, Limits.MAX_DIAGNOSTIC_TIMEOUT_MS,
        )
        prefs[Keys.UDP_PROBE_DEFAULT_ENABLED] = settings.udpProbeDefaultEnabled
    }
}
