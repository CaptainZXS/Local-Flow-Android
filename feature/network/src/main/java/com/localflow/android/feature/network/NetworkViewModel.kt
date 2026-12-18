package com.localflow.android.feature.network

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.localflow.android.domain.LocalFlowEngine
import com.localflow.android.model.EngineView
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class NetworkViewModel @Inject constructor(
    private val engine: LocalFlowEngine,
) : ViewModel() {
    val view: StateFlow<EngineView> = engine.view

    fun refresh() {
        viewModelScope.launch { engine.refresh() }
    }
}
