package com.localflow.android.feature.settings

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.localflow.android.common.EngineResult
import com.localflow.android.domain.LocalFlowEngine
import com.localflow.android.model.EngineView
import com.localflow.android.model.ExportSummary
import com.localflow.android.model.ImportSummary
import com.localflow.android.model.OperatingMode
import com.localflow.android.model.Settings
import com.localflow.android.model.TunnelScope
import com.localflow.android.model.UiMessage
import com.localflow.android.model.UiMessageKind
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val engine: LocalFlowEngine,
) : ViewModel() {
    val view: StateFlow<EngineView> = engine.view

    private val ids = AtomicLong(0)
    private val _message = MutableStateFlow<UiMessage?>(null)
    val message: StateFlow<UiMessage?> = _message.asStateFlow()

    fun consumeMessage() {
        _message.value = null
    }

    fun notify(text: String, kind: UiMessageKind = UiMessageKind.ERROR) {
        _message.value = UiMessage(ids.incrementAndGet(), text, kind)
    }

    fun updateSetting(transform: (Settings) -> Settings) {
        viewModelScope.launch {
            when (val result = engine.updateSettings(transform)) {
                is EngineResult.Success -> notify("Settings saved.", UiMessageKind.SUCCESS)
                is EngineResult.Failure -> notify(result.error.userMessage)
            }
        }
    }

    fun selectOperatingMode(mode: OperatingMode) {
        viewModelScope.launch {
            when (val result = engine.setOperatingMode(mode)) {
                is EngineResult.Success -> notify(
                    "LocalFlow is running in Monitor Mode. No VPN service or route change is performed.",
                    UiMessageKind.INFO,
                )
                is EngineResult.Failure -> notify(result.error.userMessage)
            }
        }
    }

    fun selectTunnelScope(scope: TunnelScope) {
        viewModelScope.launch {
            when (val result = engine.setTunnelScope(scope)) {
                is EngineResult.Success -> notify("Tunnel scope remains ALL_EXCEPT_WI_FI_ONLY.", UiMessageKind.INFO)
                is EngineResult.Failure -> notify(result.error.userMessage)
            }
        }
    }

    suspend fun exportBundle(uri: Uri): EngineResult<ExportSummary> = engine.exportBundle(uri)

    suspend fun importBundle(uri: Uri): EngineResult<ImportSummary> = engine.importBundle(uri)

    suspend fun exportLogs(uri: Uri): EngineResult<Unit> = engine.exportLogs(uri)

    suspend fun clearLogs(): EngineResult<Unit> = engine.clearLogs()

    fun resetSetup() {
        viewModelScope.launch {
            when (val result = engine.resetSetup()) {
                is EngineResult.Success -> notify(
                    "Setup state reset. IP rules, app policies, settings, logs, and diagnostics history were kept.",
                    UiMessageKind.SUCCESS,
                )
                is EngineResult.Failure -> notify(result.error.userMessage)
            }
        }
    }
}
