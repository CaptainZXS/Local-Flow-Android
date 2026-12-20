package com.localflow.android.feature.apps

import android.graphics.Bitmap
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.localflow.android.common.EngineResult
import com.localflow.android.domain.LocalFlowEngine
import com.localflow.android.model.AppRule
import com.localflow.android.model.EngineView
import com.localflow.android.model.NetworkPolicy
import com.localflow.android.model.UiMessage
import com.localflow.android.model.UiMessageKind
import com.localflow.android.model.VpnPolicy
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject

@HiltViewModel
class AppsViewModel @Inject constructor(
    private val engine: LocalFlowEngine,
) : ViewModel() {
    val view: StateFlow<EngineView> = engine.view

    private val ids = AtomicLong(0)
    private val _message = MutableStateFlow<UiMessage?>(null)
    val message: StateFlow<UiMessage?> = _message.asStateFlow()

    private val _icons = MutableStateFlow<Map<String, Bitmap?>>(emptyMap())
    val icons: StateFlow<Map<String, Bitmap?>> = _icons.asStateFlow()

    fun consumeMessage() {
        _message.value = null
    }

    fun notify(text: String, kind: UiMessageKind = UiMessageKind.ERROR) {
        _message.value = UiMessage(ids.incrementAndGet(), text, kind)
    }

    fun ensureIcons(packageNames: List<String>) {
        val missing = packageNames.distinct().filter { !_icons.value.containsKey(it) }
        if (missing.isEmpty()) return
        _icons.update { current -> current + missing.associateWith { null } }
        viewModelScope.launch {
            missing.forEach { packageName ->
                val bitmap = engine.loadAppIcon(packageName)
                if (bitmap != null) {
                    _icons.update { current -> current + (packageName to bitmap) }
                }
            }
        }
    }

    fun refreshCatalog() {
        viewModelScope.launch {
            when (val result = engine.refreshApps()) {
                is EngineResult.Success -> notify(
                    "Application catalog refreshed: ${result.value.visibleCount} visible app(s).",
                    UiMessageKind.SUCCESS,
                )
                is EngineResult.Failure -> notify(result.error.userMessage)
            }
        }
    }

    suspend fun savePolicy(
        existingRuleId: String?,
        packageName: String,
        displayName: String?,
        networkPolicy: NetworkPolicy,
        vpnPolicy: VpnPolicy,
        description: String,
    ): EngineResult<AppRule> = if (existingRuleId == null) {
        engine.addAppRule(packageName, displayName, networkPolicy, vpnPolicy, description)
    } else {
        engine.updateAppRule(existingRuleId, displayName, networkPolicy, vpnPolicy, description)
    }

    suspend fun deletePolicy(id: String): EngineResult<Unit> = engine.deleteAppRule(id)

    suspend fun approveBaseline(id: String): EngineResult<AppRule> = engine.approveAppBaseline(id)

    fun setEnabled(id: String, enabled: Boolean) {
        viewModelScope.launch {
            when (val result = engine.setAppRuleEnabled(id, enabled)) {
                is EngineResult.Success -> Unit
                is EngineResult.Failure -> notify(result.error.userMessage)
            }
        }
    }
}
