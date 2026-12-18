package com.localflow.android.data.repository

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.localflow.android.common.EngineResult
import com.localflow.android.common.LocalFlowError
import com.localflow.android.common.RuleIds
import com.localflow.android.model.OnboardingState
import com.localflow.android.model.OnboardingStep
import com.localflow.android.model.ServerConnectivityReport
import com.localflow.android.model.ServerTarget
import com.localflow.android.model.ServerTargetDraft
import com.localflow.android.model.ServerTargetValidator
import com.localflow.android.model.VpnUserChoice
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Persistent guided-setup state stored in the application's DataStore Preferences.
 * Setup state is intentionally separate from IP rules, app policies, settings, and diagnostic history.
 */
@Singleton
class OnboardingRepository @Inject constructor(
    private val dataStore: DataStore<Preferences>,
) {
    private object Keys {
        val COMPLETED = booleanPreferencesKey("onboarding_completed")
        val SKIPPED = booleanPreferencesKey("onboarding_skipped")
        val CURRENT_STEP = intPreferencesKey("onboarding_current_step")
        val COMPLETED_STEPS = stringPreferencesKey("onboarding_completed_steps")
        val VPN_CHOICE = stringPreferencesKey("onboarding_vpn_choice")
        val APP_PACKAGE = stringPreferencesKey("onboarding_sharing_app_package")
        val APP_LABEL = stringPreferencesKey("onboarding_sharing_app_label")
        val TARGETS = stringPreferencesKey("onboarding_server_targets")
        val ACTIVE_TARGET_ID = stringPreferencesKey("onboarding_active_target_id")
        val LAST_TEST = stringPreferencesKey("onboarding_last_test_report")
        val UPDATED_AT = longPreferencesKey("onboarding_updated_at")
    }

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }
    private val targetsSerializer = ListSerializer(ServerTarget.serializer())

    val state: Flow<OnboardingState> = dataStore.data
        .catch { error ->
            if (error is IOException) emit(emptyPreferences()) else throw error
        }
        .map(::parsePreferences)

    suspend fun current(): OnboardingState = state.first()

    suspend fun update(transform: (OnboardingState) -> OnboardingState): OnboardingState {
        var saved: OnboardingState? = null
        dataStore.edit { prefs ->
            val current = parsePreferences(prefs)
            val transformed = transform(current)
            val updated = transformed.copy(
                isLoaded = true,
                currentStep = OnboardingStep.clampIndex(transformed.currentStep),
                lastUpdatedEpochMs = System.currentTimeMillis(),
            )
            writePreferences(prefs, updated)
            saved = updated
        }
        return saved ?: current()
    }

    suspend fun setStep(step: Int): OnboardingState = update { it.copy(currentStep = OnboardingStep.clampIndex(step)) }

    suspend fun markStepCompleted(step: Int): OnboardingState = update {
        it.copy(completedSteps = it.completedSteps + OnboardingStep.clampIndex(step))
    }

    suspend fun saveVpnChoice(choice: VpnUserChoice?): OnboardingState = update { it.copy(vpnChoice = choice) }

    suspend fun saveSharingApp(packageName: String?, label: String?): OnboardingState = update {
        if (packageName.isNullOrBlank()) {
            it.copy(selectedAppPackage = null, selectedAppLabel = null)
        } else {
            it.copy(selectedAppPackage = packageName.trim(), selectedAppLabel = label?.trim()?.takeIf { v -> v.isNotEmpty() } ?: packageName)
        }
    }

    suspend fun saveServerTarget(
        targetId: String?,
        draft: ServerTargetDraft,
        nowMs: Long = System.currentTimeMillis(),
    ): EngineResult<ServerTarget> {
        val validation = ServerTargetValidator.validate(draft)
        if (!validation.isValid) {
            val message = validation.hostError ?: validation.portError ?: validation.nameError ?: "Enter a valid server address and port."
            val field = when {
                validation.hostError != null -> "host"
                validation.portError != null -> "port"
                else -> "name"
            }
            return EngineResult.Failure(LocalFlowError.Validation(message, field = field))
        }
        val host = validation.normalizedHost!!
        val port = validation.normalizedPort!!
        val normalizedName = validation.normalizedName
        var result: EngineResult<ServerTarget>? = null
        var activeChanged = false
        var endpointChanged = false
        dataStore.edit { prefs ->
            val current = parsePreferences(prefs)
            val existing = targetId?.let { id -> current.serverTargets.firstOrNull { it.id == id } }
            if (targetId != null && existing == null) {
                result = EngineResult.Failure(LocalFlowError.NotFound("That server target no longer exists."))
                return@edit
            }
            val duplicate = current.serverTargets.firstOrNull { target ->
                target.id != existing?.id &&
                    target.host.equals(host, ignoreCase = true) &&
                    target.port == port
            }
            if (duplicate != null) {
                result = EngineResult.Failure(
                    LocalFlowError.Conflict("A server target with $host:$port already exists (${duplicate.displayLabel})."),
                )
                return@edit
            }
            val saved = if (existing == null) {
                ServerTarget(
                    id = RuleIds.newId(),
                    displayName = normalizedName,
                    host = host,
                    port = port,
                    protocol = draft.protocol,
                    createdAtEpochMs = nowMs,
                    updatedAtEpochMs = nowMs,
                )
            } else {
                existing.copy(
                    displayName = normalizedName,
                    host = host,
                    port = port,
                    protocol = draft.protocol,
                    updatedAtEpochMs = nowMs,
                )
            }
            val targets = if (existing == null) {
                current.serverTargets + saved
            } else {
                current.serverTargets.map { if (it.id == saved.id) saved else it }
            }
            activeChanged = current.activeServerTargetId != saved.id
            endpointChanged = existing == null || existing.host != saved.host || existing.port != saved.port
            val keepReport = !activeChanged && !endpointChanged
            val updated = current.copy(
                serverTargets = targets,
                activeServerTargetId = saved.id,
                lastTestReport = if (keepReport) current.lastTestReport else null,
                lastUpdatedEpochMs = nowMs,
            )
            writePreferences(prefs, updated)
            result = EngineResult.Success(saved)
        }
        return result ?: EngineResult.Failure(LocalFlowError.Storage("Could not save the server target."))
    }

    suspend fun selectServerTarget(id: String): EngineResult<Unit> {
        var result: EngineResult<Unit>? = null
        dataStore.edit { prefs ->
            val current = parsePreferences(prefs)
            val target = current.serverTargets.firstOrNull { it.id == id }
            if (target == null) {
                result = EngineResult.Failure(LocalFlowError.NotFound("That server target no longer exists."))
                return@edit
            }
            val activeChanged = current.activeServerTargetId != id
            val updated = current.copy(
                activeServerTargetId = id,
                lastTestReport = if (activeChanged) null else current.lastTestReport,
                lastUpdatedEpochMs = System.currentTimeMillis(),
            )
            writePreferences(prefs, updated)
            result = EngineResult.Success(Unit)
        }
        return result ?: EngineResult.Failure(LocalFlowError.Storage("Could not select the server target."))
    }

    suspend fun deleteServerTarget(id: String): EngineResult<Unit> {
        var result: EngineResult<Unit>? = null
        dataStore.edit { prefs ->
            val current = parsePreferences(prefs)
            val removed = current.serverTargets.firstOrNull { it.id == id }
            if (removed == null) {
                result = EngineResult.Failure(LocalFlowError.NotFound("That server target no longer exists."))
                return@edit
            }
            val remaining = current.serverTargets.filterNot { it.id == id }
            val newActive = when {
                current.activeServerTargetId == id -> remaining.lastOrNull()?.id
                current.activeServerTargetId != null && remaining.any { it.id == current.activeServerTargetId } ->
                    current.activeServerTargetId
                else -> remaining.lastOrNull()?.id
            }
            val reportMatchesRemoved = current.lastTestReport?.let { report ->
                report.host.equals(removed.host, ignoreCase = true) && report.port == removed.port
            } == true
            val updated = current.copy(
                serverTargets = remaining,
                activeServerTargetId = newActive,
                lastTestReport = if (reportMatchesRemoved || newActive != current.activeServerTargetId) null else current.lastTestReport,
                lastUpdatedEpochMs = System.currentTimeMillis(),
            )
            writePreferences(prefs, updated)
            result = EngineResult.Success(Unit)
        }
        return result ?: EngineResult.Failure(LocalFlowError.Storage("Could not delete the server target."))
    }

    suspend fun saveLastTestReport(report: ServerConnectivityReport): OnboardingState = update {
        it.copy(lastTestReport = report)
    }

    suspend fun completeOnboarding(): OnboardingState = update {
        it.copy(
            completed = true,
            skipped = false,
            currentStep = OnboardingStep.LastIndex,
            completedSteps = it.completedSteps + OnboardingStep.entries.map { step -> step.index },
        )
    }

    suspend fun skipOnboarding(): OnboardingState = update {
        it.copy(skipped = true)
    }

    suspend fun resetSetup(): OnboardingState = update {
        OnboardingState(isLoaded = true, lastUpdatedEpochMs = System.currentTimeMillis())
    }

    private fun parsePreferences(prefs: Preferences): OnboardingState {
        val targets = decodeTargets(prefs[Keys.TARGETS])
        val report = decodeReport(prefs[Keys.LAST_TEST])
        val completedSteps = prefs[Keys.COMPLETED_STEPS]
            ?.split(',')
            ?.mapNotNull { it.trim().toIntOrNull() }
            ?.filter { it in 0..OnboardingStep.LastIndex }
            ?.toSet()
            .orEmpty()
        return OnboardingState(
            isLoaded = true,
            completed = prefs[Keys.COMPLETED] ?: false,
            skipped = prefs[Keys.SKIPPED] ?: false,
            currentStep = OnboardingStep.clampIndex(prefs[Keys.CURRENT_STEP] ?: 0),
            completedSteps = completedSteps,
            vpnChoice = VpnUserChoice.fromWire(prefs[Keys.VPN_CHOICE]),
            selectedAppPackage = prefs[Keys.APP_PACKAGE]?.takeIf { it.isNotBlank() },
            selectedAppLabel = prefs[Keys.APP_LABEL]?.takeIf { it.isNotBlank() },
            serverTargets = targets,
            activeServerTargetId = prefs[Keys.ACTIVE_TARGET_ID]?.takeIf { id -> targets.any { it.id == id } }
                ?: targets.lastOrNull()?.id,
            lastTestReport = report,
            lastUpdatedEpochMs = prefs[Keys.UPDATED_AT]?.takeIf { it > 0L },
        )
    }

    private fun writePreferences(prefs: MutablePreferences, state: OnboardingState) {
        prefs[Keys.COMPLETED] = state.completed
        prefs[Keys.SKIPPED] = state.skipped
        prefs[Keys.CURRENT_STEP] = OnboardingStep.clampIndex(state.currentStep)
        val steps = state.completedSteps.filter { it in 0..OnboardingStep.LastIndex }.sorted()
        if (steps.isEmpty()) prefs.remove(Keys.COMPLETED_STEPS) else prefs[Keys.COMPLETED_STEPS] = steps.joinToString(",")
        val vpn = state.vpnChoice
        if (vpn == null) prefs.remove(Keys.VPN_CHOICE) else prefs[Keys.VPN_CHOICE] = vpn.wire
        val appPackage = state.selectedAppPackage
        if (appPackage.isNullOrBlank()) {
            prefs.remove(Keys.APP_PACKAGE)
            prefs.remove(Keys.APP_LABEL)
        } else {
            prefs[Keys.APP_PACKAGE] = appPackage
            val label = state.selectedAppLabel
            if (label.isNullOrBlank()) prefs.remove(Keys.APP_LABEL) else prefs[Keys.APP_LABEL] = label
        }
        if (state.serverTargets.isEmpty()) {
            prefs.remove(Keys.TARGETS)
        } else {
            prefs[Keys.TARGETS] = json.encodeToString(targetsSerializer, state.serverTargets)
        }
        val active = state.activeServerTargetId?.takeIf { id -> state.serverTargets.any { it.id == id } }
        if (active == null) prefs.remove(Keys.ACTIVE_TARGET_ID) else prefs[Keys.ACTIVE_TARGET_ID] = active
        val report = state.lastTestReport
        if (report == null) prefs.remove(Keys.LAST_TEST) else prefs[Keys.LAST_TEST] = json.encodeToString(report)
        val updated = state.lastUpdatedEpochMs
        if (updated == null) prefs.remove(Keys.UPDATED_AT) else prefs[Keys.UPDATED_AT] = updated
    }

    private fun decodeTargets(raw: String?): List<ServerTarget> {
        if (raw.isNullOrBlank()) return emptyList()
        return try {
            json.decodeFromString(targetsSerializer, raw)
                .filter { it.host.isNotBlank() && it.port in 1..65535 }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun decodeReport(raw: String?): ServerConnectivityReport? {
        if (raw.isNullOrBlank()) return null
        return try {
            json.decodeFromString(ServerConnectivityReport.serializer(), raw)
        } catch (_: Exception) {
            null
        }
    }
}
