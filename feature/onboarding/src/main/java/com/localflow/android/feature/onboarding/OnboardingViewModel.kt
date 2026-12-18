package com.localflow.android.feature.onboarding

import android.graphics.Bitmap
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.localflow.android.common.EngineResult
import com.localflow.android.domain.LocalFlowEngine
import com.localflow.android.model.EngineView
import com.localflow.android.model.OnboardingStep
import com.localflow.android.model.PathProbeResult
import com.localflow.android.model.ServerConnectivityReport
import com.localflow.android.model.ServerProtocol
import com.localflow.android.model.ServerTarget
import com.localflow.android.model.ServerTargetDraft
import com.localflow.android.model.ServerTargetValidation
import com.localflow.android.model.ServerTargetValidator
import com.localflow.android.model.ServerTestProgress
import com.localflow.android.model.VpnDetectionState
import com.localflow.android.model.VpnDetectionStatus
import com.localflow.android.model.VpnUserChoice
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class OnboardingUiState(
    val view: EngineView = EngineView(),
    val step: Int = 0,
    val vpnChoice: VpnUserChoice? = null,
    val appQuery: String = "",
    val icons: Map<String, Bitmap?> = emptyMap(),
    val serverDraft: ServerTargetDraft = ServerTargetDraft(),
    val editingTargetId: String? = null,
    val serverValidation: ServerTargetValidation = ServerTargetValidator.validate(ServerTargetDraft()),
    val testing: Boolean = false,
    val progress: ServerTestProgress? = null,
    val finishedPaths: List<PathProbeResult> = emptyList(),
    val report: ServerConnectivityReport? = null,
    val testError: String? = null,
    val message: String? = null,
) {
    val onboarding get() = view.onboarding

    val detectionStatus: VpnDetectionStatus
        get() = VpnDetectionState.evaluate(view.network, view.vpn, view.isLoading)

    val mismatch: VpnMismatch
        get() = OnboardingFlow.vpnMismatch(vpnChoice, detectionStatus)

    val activeTarget: ServerTarget?
        get() = view.onboarding.activeServerTarget

    /** A report is only ever a real result returned by the connectivity tester. */
    val currentReport: ServerConnectivityReport?
        get() = report ?: view.onboarding.lastTestReport

    val selectedAppPackage: String? get() = view.onboarding.selectedAppPackage
    val selectedAppLabel: String? get() = view.onboarding.selectedAppLabel

    val canContinue: Boolean
        get() = OnboardingFlow.canContinue(
            step = step,
            hasVpnChoice = vpnChoice != null,
            hasServerTarget = activeTarget != null,
            hasValidDraft = serverValidation.isValid,
            hasReport = currentReport != null,
            isTesting = testing,
        )

    val isLastStep: Boolean get() = step == OnboardingStep.LastIndex
}

@HiltViewModel
class OnboardingViewModel @Inject constructor(
    private val engine: LocalFlowEngine,
) : ViewModel() {
    private val local = MutableStateFlow(
        LocalState(
            serverValidation = ServerTargetValidator.validate(ServerTargetDraft()),
        ),
    )
    private var testJob: Job? = null

    val state: StateFlow<OnboardingUiState> =
        combine(engine.view, local) { view, localState ->
            OnboardingUiState(
                view = view,
                step = localState.step,
                vpnChoice = localState.vpnChoice ?: view.onboarding.vpnChoice,
                appQuery = localState.appQuery,
                icons = localState.icons,
                serverDraft = localState.serverDraft,
                editingTargetId = localState.editingTargetId,
                serverValidation = localState.serverValidation,
                testing = localState.testing,
                progress = localState.progress,
                finishedPaths = localState.finishedPaths,
                report = localState.report,
                testError = localState.testError,
                message = localState.message,
            )
        }.stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = OnboardingUiState(),
        )

    private data class LocalState(
        val step: Int = 0,
        val vpnChoice: VpnUserChoice? = null,
        val appQuery: String = "",
        val icons: Map<String, Bitmap?> = emptyMap(),
        val serverDraft: ServerTargetDraft = ServerTargetDraft(),
        val editingTargetId: String? = null,
        val serverValidation: ServerTargetValidation,
        val testing: Boolean = false,
        val progress: ServerTestProgress? = null,
        val finishedPaths: List<PathProbeResult> = emptyList(),
        val report: ServerConnectivityReport? = null,
        val testError: String? = null,
        val message: String? = null,
    )

    /**
     * Starts a setup session. A null [initialStep] resumes the persisted step; a non-null value is
     * used when Settings reopens a specific step without clearing saved configuration.
     */
    fun begin(initialStep: Int?) {
        testJob?.cancel()
        testJob = null
        val view = state.value.view
        val persistedStep = view.onboarding.currentStep
        val step = OnboardingStep.clampIndex(initialStep ?: persistedStep)
        val active = view.onboarding.activeServerTarget
        val draft = if (active != null) {
            ServerTargetDraft(
                displayName = active.displayName,
                host = active.host,
                portText = active.port.toString(),
                protocol = active.protocol,
            )
        } else {
            ServerTargetDraft()
        }
        local.value = LocalState(
            step = step,
            vpnChoice = view.onboarding.vpnChoice,
            serverDraft = draft,
            editingTargetId = active?.id,
            serverValidation = ServerTargetValidator.validate(draft),
        )
        if (initialStep != null) {
            viewModelScope.launch { engine.setOnboardingStep(step) }
        }
    }

    fun goTo(step: Int, markCurrentCompleted: Boolean = false) {
        val target = OnboardingStep.clampIndex(step)
        val current = state.value.step
        local.update { it.copy(step = target, message = null) }
        viewModelScope.launch {
            if (markCurrentCompleted && target > current) {
                engine.markOnboardingStepCompleted(current)
            }
            engine.setOnboardingStep(target)
        }
    }

    fun next() {
        val current = state.value
        if (!current.canContinue) {
            local.update { it.copy(message = "Finish this step before continuing.") }
            return
        }
        val target = OnboardingFlow.nextStep(current.step)
        goTo(target, markCurrentCompleted = true)
    }

    fun back() {
        goTo(OnboardingFlow.previousStep(state.value.step))
    }

    fun selectVpnChoice(choice: VpnUserChoice) {
        local.update { it.copy(vpnChoice = choice, message = null) }
        viewModelScope.launch { engine.saveOnboardingVpnChoice(choice) }
    }

    /** Re-reads the real Android network state; never derives VPN status from the declaration. */
    fun recheckNetwork() {
        viewModelScope.launch { engine.refresh() }
    }

    fun setAppQuery(query: String) {
        local.update { it.copy(appQuery = query) }
    }

    fun selectSharingApp(packageName: String, label: String) {
        viewModelScope.launch {
            when (val result = engine.saveSharingApp(packageName, label)) {
                is EngineResult.Success -> local.update { it.copy(message = null) }
                is EngineResult.Failure -> local.update { it.copy(message = result.error.userMessage) }
            }
        }
    }

    fun clearSharingApp() {
        viewModelScope.launch { engine.saveSharingApp(null, null) }
    }

    fun refreshCatalog() {
        viewModelScope.launch {
            when (val result = engine.refreshApps()) {
                is EngineResult.Success -> local.update { it.copy(message = null) }
                is EngineResult.Failure -> local.update { it.copy(message = result.error.userMessage) }
            }
        }
    }

    fun ensureIcons(packageNames: List<String>) {
        val missing = packageNames.distinct().filter { !local.value.icons.containsKey(it) }
        if (missing.isEmpty()) return
        val placeholders: Map<String, Bitmap?> = missing.associateWith { null }
        local.update { it.copy(icons = it.icons + placeholders) }
        viewModelScope.launch {
            missing.forEach { packageName ->
                val bitmap = engine.loadAppIcon(packageName)
                if (bitmap != null) {
                    local.update { it.copy(icons = it.icons + (packageName to bitmap)) }
                }
            }
        }
    }

    fun updateDraft(transform: (ServerTargetDraft) -> ServerTargetDraft) {
        local.update { current ->
            val draft = transform(current.serverDraft)
            current.copy(serverDraft = draft, serverValidation = ServerTargetValidator.validate(draft), message = null)
        }
    }

    fun editTarget(target: ServerTarget) {
        local.update {
            it.copy(
                editingTargetId = target.id,
                serverDraft = ServerTargetDraft(
                    displayName = target.displayName,
                    host = target.host,
                    portText = target.port.toString(),
                    protocol = target.protocol,
                ),
                serverValidation = ServerTargetValidator.validate(
                    ServerTargetDraft(target.displayName, target.host, target.port.toString(), target.protocol),
                ),
            )
        }
    }

    fun newTarget() {
        local.update {
            it.copy(
                editingTargetId = null,
                serverDraft = ServerTargetDraft(),
                serverValidation = ServerTargetValidator.validate(ServerTargetDraft()),
            )
        }
    }

    fun selectTarget(target: ServerTarget) {
        viewModelScope.launch { engine.selectServerTarget(target.id) }
    }

    fun deleteTarget(target: ServerTarget) {
        viewModelScope.launch {
            when (val result = engine.deleteServerTarget(target.id)) {
                is EngineResult.Success -> local.update {
                    if (it.editingTargetId == target.id) {
                        it.copy(editingTargetId = null, serverDraft = ServerTargetDraft(), report = null)
                    } else {
                        it
                    }
                }
                is EngineResult.Failure -> local.update { it.copy(message = result.error.userMessage) }
            }
        }
    }

    /** Validates and persists the draft, then advances to the connection test. */
    fun saveServerAndContinue() {
        val current = state.value
        if (!current.serverValidation.isValid) {
            local.update {
                it.copy(
                    message = current.serverValidation.hostError
                        ?: current.serverValidation.portError
                        ?: "Enter a valid server address and port.",
                )
            }
            return
        }
        viewModelScope.launch {
            when (val result = engine.saveServerTarget(current.editingTargetId, current.serverDraft)) {
                is EngineResult.Success -> {
                    local.update { it.copy(report = null, testError = null, progress = null, finishedPaths = emptyList()) }
                    goTo(OnboardingStep.CONNECTIVITY_TEST.index, markCurrentCompleted = true)
                }
                is EngineResult.Failure -> local.update { it.copy(message = result.error.userMessage) }
            }
        }
    }

    fun startTest() {
        if (local.value.testing) return
        val target = state.value.activeTarget
        if (target == null) {
            local.update { it.copy(message = "Add a server address before testing the connection.") }
            return
        }
        local.update {
            it.copy(
                testing = true,
                progress = null,
                finishedPaths = emptyList(),
                report = null,
                testError = null,
                message = null,
            )
        }
        testJob = viewModelScope.launch {
            val result = engine.runServerConnectivityTest { progress ->
                local.update { current ->
                    current.copy(
                        progress = progress,
                        finishedPaths = progress.completedPath?.let { path ->
                            (current.finishedPaths.filterNot { it.pathId == path.pathId } + path)
                        } ?: current.finishedPaths,
                    )
                }
            }
            when (result) {
                is EngineResult.Success -> local.update { it.copy(testing = false, report = result.value) }
                is EngineResult.Failure -> local.update {
                    it.copy(testing = false, testError = result.error.userMessage)
                }
            }
        }
    }

    fun cancelTest() {
        testJob?.cancel()
        testJob = null
        local.update { it.copy(testing = false, progress = null) }
    }

    fun retest() {
        local.update { it.copy(report = null, testError = null) }
        goTo(OnboardingStep.CONNECTIVITY_TEST.index)
    }

    fun openResult() {
        if (state.value.currentReport == null) {
            local.update { it.copy(message = "Run the connection test before viewing results.") }
            return
        }
        goTo(OnboardingStep.RESULT.index, markCurrentCompleted = true)
    }

    fun finish(onDone: () -> Unit) {
        viewModelScope.launch {
            when (val result = engine.completeOnboarding()) {
                is EngineResult.Success -> onDone()
                is EngineResult.Failure -> local.update { it.copy(message = result.error.userMessage) }
            }
        }
    }

    fun skip(onDone: () -> Unit) {
        cancelTest()
        viewModelScope.launch {
            when (val result = engine.skipOnboarding()) {
                is EngineResult.Success -> onDone()
                is EngineResult.Failure -> local.update { it.copy(message = result.error.userMessage) }
            }
        }
    }

    fun clearMessage() {
        local.update { it.copy(message = null) }
    }

    fun setProtocol(protocol: ServerProtocol) {
        updateDraft { it.copy(protocol = protocol) }
    }

    override fun onCleared() {
        testJob?.cancel()
        super.onCleared()
    }
}
