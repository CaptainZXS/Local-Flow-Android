package com.localflow.android.feature.dashboard

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.localflow.android.common.EngineResult
import com.localflow.android.domain.LocalFlowEngine
import com.localflow.android.model.EngineView
import com.localflow.android.model.PathProbeResult
import com.localflow.android.model.ServerConnectivityReport
import com.localflow.android.model.ServerTestProgress
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class DashboardTestState(
    val testing: Boolean = false,
    val progress: ServerTestProgress? = null,
    val paths: List<PathProbeResult> = emptyList(),
    val report: ServerConnectivityReport? = null,
    val error: String? = null,
) {
    val isVisible: Boolean get() = testing || report != null || error != null
}

@HiltViewModel
class DashboardViewModel @Inject constructor(
    private val engine: LocalFlowEngine,
) : ViewModel() {
    val view: StateFlow<EngineView> = engine.view

    private val _test = MutableStateFlow(DashboardTestState())
    val test: StateFlow<DashboardTestState> = _test.asStateFlow()
    private var testJob: Job? = null

    fun refresh() {
        viewModelScope.launch { engine.refresh() }
    }

    fun testConnection() {
        if (_test.value.testing) return
        _test.value = DashboardTestState(testing = true)
        testJob = viewModelScope.launch {
            val result = engine.runServerConnectivityTest { progress ->
                _test.update { current ->
                    current.copy(
                        progress = progress,
                        paths = progress.completedPath?.let { path ->
                            current.paths.filterNot { it.pathId == path.pathId } + path
                        } ?: current.paths,
                    )
                }
            }
            when (result) {
                is EngineResult.Success -> _test.update { it.copy(testing = false, report = result.value) }
                is EngineResult.Failure -> _test.update { it.copy(testing = false, error = result.error.userMessage) }
            }
        }
    }

    fun cancelTest() {
        testJob?.cancel()
        testJob = null
        _test.update { it.copy(testing = false, progress = null) }
    }

    fun dismissTest() {
        if (_test.value.testing) return
        _test.value = DashboardTestState()
    }
}
