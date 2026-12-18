package com.localflow.android.feature.diagnostics

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.localflow.android.common.EngineResult
import com.localflow.android.common.IpV4
import com.localflow.android.common.Limits
import com.localflow.android.domain.LocalFlowEngine
import com.localflow.android.model.DiagnosticPathKind
import com.localflow.android.model.DiagnosticReport
import com.localflow.android.model.DiagnosticRequest
import com.localflow.android.model.EngineView
import com.localflow.android.model.IpRule
import com.localflow.android.model.UiMessage
import com.localflow.android.model.UiMessageKind
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject

@HiltViewModel
class DiagnosticsViewModel @Inject constructor(
    private val engine: LocalFlowEngine,
    savedStateHandle: SavedStateHandle,
) : ViewModel() {
    val view: StateFlow<EngineView> = engine.view

    private val ids = AtomicLong(0)
    private val _message = MutableStateFlow<UiMessage?>(null)
    val message: StateFlow<UiMessage?> = _message.asStateFlow()

    private val _destination = MutableStateFlow(savedStateHandle.get<String>("host").orEmpty())
    val destination: StateFlow<String> = _destination.asStateFlow()

    private val _portText = MutableStateFlow(savedStateHandle.get<String>("port").orEmpty())
    val portText: StateFlow<String> = _portText.asStateFlow()

    private val _ruleId = MutableStateFlow(savedStateHandle.get<String>("ruleId")?.takeIf { it.isNotBlank() })
    val ruleId: StateFlow<String?> = _ruleId.asStateFlow()

    private val _selectedNetworkKey = MutableStateFlow<String?>(null)
    val selectedNetworkKey: StateFlow<String?> = _selectedNetworkKey.asStateFlow()

    private val _timeoutMs = MutableStateFlow(
        engine.view.value.settings.diagnosticTimeoutMs.coerceIn(
            Limits.MIN_DIAGNOSTIC_TIMEOUT_MS,
            Limits.MAX_DIAGNOSTIC_TIMEOUT_MS,
        ),
    )
    val timeoutMs: StateFlow<Int> = _timeoutMs.asStateFlow()

    private val _udpEnabled = MutableStateFlow(engine.view.value.settings.udpProbeDefaultEnabled)
    val udpEnabled: StateFlow<Boolean> = _udpEnabled.asStateFlow()

    private val _destinationError = MutableStateFlow<String?>(null)
    val destinationError: StateFlow<String?> = _destinationError.asStateFlow()

    private val _portError = MutableStateFlow<String?>(null)
    val portError: StateFlow<String?> = _portError.asStateFlow()

    private val _isRunning = MutableStateFlow(false)
    val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

    private val _selectedReport = MutableStateFlow<DiagnosticReport?>(null)
    val selectedReport: StateFlow<DiagnosticReport?> = _selectedReport.asStateFlow()

    private var runJob: Job? = null

    fun consumeMessage() {
        _message.value = null
    }

    fun notify(text: String, kind: UiMessageKind = UiMessageKind.ERROR) {
        _message.value = UiMessage(ids.incrementAndGet(), text, kind)
    }

    fun updateDestination(value: String) {
        _destination.value = value.take(64)
        _destinationError.value = null
        val matching = view.value.ipRuleViews.firstOrNull { it.rule.ip == value.trim() && _ruleId.value == it.rule.id }
        if (matching == null && _ruleId.value != null) {
            val stillSameRule = view.value.ipRuleViews.firstOrNull { it.rule.id == _ruleId.value }?.rule?.ip == value.trim()
            if (!stillSameRule) _ruleId.value = null
        }
    }

    fun updatePort(value: String) {
        _portText.value = value.filter { it.isDigit() }.take(5)
        _portError.value = null
    }

    fun selectNetwork(runtimeKey: String?) {
        _selectedNetworkKey.value = runtimeKey
    }

    fun setTimeoutMs(value: Int) {
        _timeoutMs.value = value.coerceIn(Limits.MIN_DIAGNOSTIC_TIMEOUT_MS, Limits.MAX_DIAGNOSTIC_TIMEOUT_MS)
    }

    fun setUdpEnabled(value: Boolean) {
        _udpEnabled.value = value
    }

    fun prefillFromRule(rule: IpRule) {
        _destination.value = rule.ip
        _portText.value = rule.port?.toString().orEmpty()
        _ruleId.value = rule.id
        _destinationError.value = null
        _portError.value = null
    }

    fun clearPrefill() {
        _ruleId.value = null
    }

    fun selectReport(report: DiagnosticReport) {
        _selectedReport.value = report
    }

    fun runDiagnostic() {
        if (_isRunning.value) return
        val ipCheck = IpV4.validate(_destination.value)
        if (ipCheck is IpV4.Result.Invalid) {
            _destinationError.value = ipCheck.reason
            return
        }
        val canonicalIp = (ipCheck as IpV4.Result.Valid).canonical
        val port: Int? = if (_portText.value.isBlank()) {
            null
        } else {
            val parsed = _portText.value.trim().toIntOrNull()
            if (parsed == null || parsed !in 1..65535) {
                _portError.value = "Port must be between 1 and 65535, or leave blank."
                return
            }
            parsed
        }
        _destinationError.value = null
        _portError.value = null
        val snapshot = view.value.network
        val selectedKey = _selectedNetworkKey.value
        val selected = selectedKey?.let { key -> snapshot.networks.firstOrNull { it.runtimeKey == key } }
        val request = DiagnosticRequest(
            destination = canonicalIp,
            port = port,
            selectedNetworkKey = selectedKey,
            selectedNetworkLabel = when {
                selectedKey == null -> "System default"
                selected != null -> selected.selectorLabel
                else -> "Selected network unavailable"
            },
            selectedInterfaceName = selected?.interfaceName,
            selectedGateway = selected?.routes?.firstOrNull { it.isDefault }?.gateway,
            timeoutMs = _timeoutMs.value.coerceIn(Limits.MIN_DIAGNOSTIC_TIMEOUT_MS, Limits.MAX_DIAGNOSTIC_TIMEOUT_MS),
            udpProbeEnabled = _udpEnabled.value,
            matchingRuleId = _ruleId.value,
        )
        _isRunning.value = true
        runJob = viewModelScope.launch {
            try {
                when (val result = engine.runDiagnostic(request)) {
                    is EngineResult.Success -> {
                        _selectedReport.value = result.value
                        if (result.value.outcome == com.localflow.android.model.DiagnosticOutcome.CONNECTIVITY_VERIFIED) {
                            notify("Diagnostic completed: TCP connection verified.", UiMessageKind.SUCCESS)
                        } else if (result.value.outcome == com.localflow.android.model.DiagnosticOutcome.CONFIGURED) {
                            notify("Diagnostic completed without a TCP port; no service was tested.", UiMessageKind.INFO)
                        } else {
                            notify(
                                "Diagnostic completed: ${result.value.outcome.wire}" +
                                    (result.value.failureKind?.let { " (${it.token})" } ?: ""),
                                UiMessageKind.WARNING,
                            )
                        }
                    }
                    is EngineResult.Failure -> notify(result.error.userMessage)
                }
            } catch (error: CancellationException) {
                _message.value = UiMessage(ids.incrementAndGet(), "Diagnostic cancelled. The socket was closed.", UiMessageKind.INFO)
                throw error
            } finally {
                _isRunning.value = false
                runJob = null
            }
        }
    }

    fun cancelDiagnostic() {
        runJob?.cancel()
    }

    suspend fun clearHistory(): EngineResult<Unit> {
        val result = engine.clearDiagnosticHistory()
        if (result is EngineResult.Success) {
            _selectedReport.value = null
            notify("Diagnostic history cleared.", UiMessageKind.SUCCESS)
        }
        return result
    }

    fun refresh() {
        viewModelScope.launch { engine.refresh() }
    }

    fun defaultTimeoutForSettings(): Int = view.value.settings.diagnosticTimeoutMs
}
