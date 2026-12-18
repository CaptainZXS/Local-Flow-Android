package com.localflow.android.feature.rules

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.localflow.android.common.EngineResult
import com.localflow.android.common.LocalFlowError
import com.localflow.android.domain.LocalFlowEngine
import com.localflow.android.model.EngineView
import com.localflow.android.model.IpRule
import com.localflow.android.model.IpRuleDraft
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
class RulesViewModel @Inject constructor(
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

    suspend fun saveRule(existingId: String?, draft: IpRuleDraft): EngineResult<IpRule> =
        if (existingId == null) engine.addIpRule(draft) else engine.updateIpRule(existingId, draft)

    suspend fun deleteRule(id: String): EngineResult<Unit> = engine.deleteIpRule(id)

    fun setEnabled(id: String, enabled: Boolean) {
        viewModelScope.launch {
            val result = engine.setIpRuleEnabled(id, enabled)
            if (result is EngineResult.Failure) {
                notify(result.error.userMessage)
            }
        }
    }

    fun refresh() {
        viewModelScope.launch { engine.refresh() }
    }

    fun errorText(error: LocalFlowError): String = error.userMessage
}
