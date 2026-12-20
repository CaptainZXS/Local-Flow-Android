package com.localflow.android.domain

import android.graphics.Bitmap
import android.net.Uri
import com.localflow.android.common.EngineResult
import com.localflow.android.common.Limits
import com.localflow.android.common.LocalFlowError
import com.localflow.android.model.AppRule
import com.localflow.android.model.AppRuleView
import com.localflow.android.model.CatalogSummary
import com.localflow.android.model.DiagnosticReport
import com.localflow.android.model.DiagnosticRequest
import com.localflow.android.model.EngineView
import com.localflow.android.model.ExportSummary
import com.localflow.android.model.ImportSummary
import com.localflow.android.model.IpRule
import com.localflow.android.model.IpRuleDraft
import com.localflow.android.model.IpRuleView
import com.localflow.android.model.NetworkPolicy
import com.localflow.android.model.OnboardingState
import com.localflow.android.model.OperatingMode
import com.localflow.android.model.ServerConnectivityReport
import com.localflow.android.model.ServerTarget
import com.localflow.android.model.ServerTargetDraft
import com.localflow.android.model.ServerTestProgress
import com.localflow.android.model.Settings
import com.localflow.android.model.TunnelScope
import com.localflow.android.model.UiMessage
import com.localflow.android.model.VpnPolicy
import com.localflow.android.model.VpnProfileSummary
import com.localflow.android.model.VpnRuntimeSnapshot
import com.localflow.android.model.VpnUserChoice
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow

interface LocalFlowEngine {
    val view: StateFlow<EngineView>
    val messages: SharedFlow<UiMessage>

    suspend fun start()
    fun close()

    suspend fun refresh()
    suspend fun refreshApps(): EngineResult<CatalogSummary>
    suspend fun loadAppIcon(packageName: String): Bitmap?

    suspend fun addIpRule(draft: IpRuleDraft): EngineResult<IpRule>
    suspend fun updateIpRule(id: String, draft: IpRuleDraft): EngineResult<IpRule>
    suspend fun deleteIpRule(id: String): EngineResult<Unit>
    suspend fun setIpRuleEnabled(id: String, enabled: Boolean): EngineResult<Unit>

    suspend fun addAppRule(
        packageName: String,
        displayName: String?,
        networkPolicy: NetworkPolicy,
        vpnPolicy: VpnPolicy,
        description: String,
    ): EngineResult<AppRule>

    suspend fun updateAppRule(
        id: String,
        displayName: String?,
        networkPolicy: NetworkPolicy,
        vpnPolicy: VpnPolicy,
        description: String,
    ): EngineResult<AppRule>
    suspend fun deleteAppRule(id: String): EngineResult<Unit>
    suspend fun setAppRuleEnabled(id: String, enabled: Boolean): EngineResult<Unit>
    suspend fun approveAppBaseline(id: String): EngineResult<AppRule>

    suspend fun runDiagnostic(request: DiagnosticRequest): EngineResult<DiagnosticReport>
    suspend fun clearDiagnosticHistory(): EngineResult<Unit>

    suspend fun updateSettings(transform: (Settings) -> Settings): EngineResult<Settings>
    suspend fun setOperatingMode(mode: OperatingMode): EngineResult<Settings>
    suspend fun setTunnelScope(scope: TunnelScope): EngineResult<Settings>

    /** Validates and stores a WireGuard profile encrypted at rest; refused while connected. */
    suspend fun saveVpnProfile(configText: String): EngineResult<VpnProfileSummary>
    suspend fun clearVpnProfile(): EngineResult<Unit>

    /**
     * Establishes LocalFlow VPN using the stored profile and current policies. The UI must have
     * obtained Android VPN consent through VpnService.prepare() before calling this.
     */
    suspend fun connectVpn(): EngineResult<VpnRuntimeSnapshot>
    suspend fun disconnectVpn(): EngineResult<VpnRuntimeSnapshot>

    suspend fun exportBundle(uri: Uri): EngineResult<ExportSummary>
    suspend fun importBundle(uri: Uri): EngineResult<ImportSummary>
    suspend fun clearLogs(): EngineResult<Unit>
    suspend fun exportLogs(uri: Uri): EngineResult<Unit>

    suspend fun runBackgroundCheck(): EngineResult<Unit>

    // Guided first-run setup and saved server targets.
    suspend fun setOnboardingStep(step: Int): EngineResult<Unit>
    suspend fun markOnboardingStepCompleted(step: Int): EngineResult<Unit>
    suspend fun saveOnboardingVpnChoice(choice: VpnUserChoice?): EngineResult<OnboardingState>
    suspend fun saveSharingApp(packageName: String?, label: String?): EngineResult<OnboardingState>
    suspend fun saveServerTarget(targetId: String?, draft: ServerTargetDraft): EngineResult<ServerTarget>
    suspend fun selectServerTarget(id: String): EngineResult<Unit>
    suspend fun deleteServerTarget(id: String): EngineResult<Unit>
    suspend fun runServerConnectivityTest(
        targetId: String? = null,
        onProgress: (ServerTestProgress) -> Unit = {},
    ): EngineResult<ServerConnectivityReport>
    suspend fun completeOnboarding(): EngineResult<Unit>
    suspend fun skipOnboarding(): EngineResult<Unit>
    suspend fun resetSetup(): EngineResult<Unit>
}
