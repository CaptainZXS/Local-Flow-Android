package com.localflow.android.feature.settings

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.localflow.android.common.EngineResult
import com.localflow.android.common.LocalFlowError
import com.localflow.android.domain.LocalFlowEngine
import com.localflow.android.model.EngineView
import com.localflow.android.model.ExportSummary
import com.localflow.android.model.ImportSummary
import com.localflow.android.model.OperatingMode
import com.localflow.android.model.Settings
import com.localflow.android.model.TunnelScope
import com.localflow.android.model.UiMessage
import com.localflow.android.model.UiMessageKind
import com.localflow.android.model.VpnProfileSummary
import com.localflow.android.model.VpnRuntimeSnapshot
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val engine: LocalFlowEngine,
    @ApplicationContext private val context: Context,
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
                is EngineResult.Success -> {
                    if (result.value.operatingMode == OperatingMode.LOCALFLOW_VPN) {
                        notify(
                            "LocalFlow VPN Mode selected. Press Connect and approve Android's VPN consent dialog to establish the tunnel.",
                            UiMessageKind.INFO,
                        )
                    } else {
                        notify(
                            "LocalFlow is running in Monitor Mode. No VPN service or route change is performed.",
                            UiMessageKind.INFO,
                        )
                    }
                }
                is EngineResult.Failure -> notify(result.error.userMessage)
            }
        }
    }

    fun selectTunnelScope(scope: TunnelScope) {
        viewModelScope.launch {
            when (val result = engine.setTunnelScope(scope)) {
                is EngineResult.Success -> notify(
                    "Tunnel scope: ${result.value.tunnelScope.displayName}. " +
                        if (result.value.operatingMode == OperatingMode.LOCALFLOW_VPN) {
                            "Active LocalFlow VPN policies are re-applied when connected."
                        } else {
                            "Saved for when LocalFlow VPN Mode is selected and connected."
                        },
                    UiMessageKind.INFO,
                )
                is EngineResult.Failure -> notify(result.error.userMessage)
            }
        }
    }

    /** Reads a selected profile file on the IO dispatcher and hands the text to the engine. */
    suspend fun importVpnProfile(uri: Uri): EngineResult<VpnProfileSummary> {
        val text = try {
            withContext(Dispatchers.IO) { readProfileText(uri) }
        } catch (e: ProfileFileTooLargeException) {
            notify("WireGuard profile file is too large (limit ${MAX_PROFILE_BYTES} bytes).", UiMessageKind.ERROR)
            return EngineResult.Failure(LocalFlowError.Validation("WireGuard profile file is too large.", field = "profile"))
        } catch (e: Exception) {
            notify("Could not read the selected WireGuard profile file.", UiMessageKind.ERROR)
            return EngineResult.Failure(LocalFlowError.Storage("Could not read the selected WireGuard profile file.", e.message))
        }
        return saveVpnProfileText(text)
    }

    suspend fun saveVpnProfileText(text: String): EngineResult<VpnProfileSummary> {
        val result = engine.saveVpnProfile(text)
        when (result) {
            is EngineResult.Success -> notify(
                "WireGuard profile validated and saved encrypted with Android Keystore.",
                UiMessageKind.SUCCESS,
            )
            is EngineResult.Failure -> notify(result.error.userMessage, UiMessageKind.ERROR)
        }
        return result
    }

    suspend fun clearVpnProfile(): EngineResult<Unit> {
        val result = engine.clearVpnProfile()
        when (result) {
            is EngineResult.Success -> notify("WireGuard profile removed.", UiMessageKind.SUCCESS)
            is EngineResult.Failure -> notify(result.error.userMessage, UiMessageKind.ERROR)
        }
        return result
    }

    /**
     * Called only after Android's VPN consent result is RESULT_OK or VpnService.prepare()
     * returned null (consent already granted). The engine and WireGuard backend re-check consent.
     */
    suspend fun connectVpn(): EngineResult<VpnRuntimeSnapshot> {
        val result = engine.connectVpn()
        when (result) {
            is EngineResult.Success -> {
                val runtime = result.value
                notify(
                    if (runtime.session == com.localflow.android.model.VpnSessionState.BLOCKED_OR_FAILED) {
                        runtime.lastError ?: "LocalFlow VPN could not be established."
                    } else {
                        "LocalFlow VPN interface established. Android applies the interface application plan; " +
                            "live WireGuard handshake and byte counters appear below."
                    },
                    if (runtime.session == com.localflow.android.model.VpnSessionState.BLOCKED_OR_FAILED) {
                        UiMessageKind.ERROR
                    } else {
                        UiMessageKind.SUCCESS
                    },
                )
            }
            is EngineResult.Failure -> notify(result.error.userMessage, UiMessageKind.ERROR)
        }
        return result
    }

    suspend fun disconnectVpn(): EngineResult<VpnRuntimeSnapshot> {
        val result = engine.disconnectVpn()
        when (result) {
            is EngineResult.Success -> notify("LocalFlow VPN disconnected.", UiMessageKind.INFO)
            is EngineResult.Failure -> notify(result.error.userMessage, UiMessageKind.ERROR)
        }
        return result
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

    private fun readProfileText(uri: Uri): String {
        val input = context.contentResolver.openInputStream(uri)
            ?: throw java.io.IOException("The selected file could not be opened.")
        return input.use { stream ->
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(4096)
            var total = 0
            while (true) {
                val read = stream.read(buffer)
                if (read < 0) break
                total += read
                if (total > MAX_PROFILE_BYTES) throw ProfileFileTooLargeException()
                out.write(buffer, 0, read)
            }
            out.toString(Charsets.UTF_8.name())
        }
    }

    private class ProfileFileTooLargeException : Exception()

    private companion object {
        const val MAX_PROFILE_BYTES = 64 * 1024
    }
}
