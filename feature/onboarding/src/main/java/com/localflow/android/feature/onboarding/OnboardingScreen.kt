package com.localflow.android.feature.onboarding

import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.localflow.android.designsystem.LfBadge
import com.localflow.android.designsystem.LfBanner
import com.localflow.android.designsystem.LfBannerKind
import com.localflow.android.designsystem.LfCard
import com.localflow.android.designsystem.LfIconButton
import com.localflow.android.designsystem.LfInfoRow
import com.localflow.android.designsystem.LfLogo
import com.localflow.android.designsystem.LfPalette
import com.localflow.android.designsystem.LfPrimaryButton
import com.localflow.android.designsystem.LfSecondaryButton
import com.localflow.android.designsystem.LfTextButton
import com.localflow.android.designsystem.R
import com.localflow.android.model.NetworkTransport
import com.localflow.android.model.OnboardingStep
import com.localflow.android.model.VpnDetectionStatus
import com.localflow.android.model.VpnUserChoice

@Composable
fun OnboardingScreen(
    startStep: Int?,
    onExit: () -> Unit,
    viewModel: OnboardingViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val reducedMotion = rememberReducedMotion()
    val context = LocalContext.current

    LaunchedEffect(viewModel) { viewModel.begin(startStep) }

    // Returning from a VPN/Wi-Fi settings screen must re-read the real Android network state.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) viewModel.recheckNetwork()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(state.step, state.activeTarget?.id) {
        if (state.step == OnboardingStep.CONNECTIVITY_TEST.index &&
            !state.testing &&
            state.report == null &&
            state.activeTarget != null
        ) {
            viewModel.startTest()
        }
    }

    BackHandler {
        if (state.step > 0) viewModel.back() else onExit()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(LfPalette.Background)
            .windowInsetsPadding(WindowInsets.safeDrawing),
    ) {
        SetupHeader(
            step = state.step,
            progress = OnboardingFlow.progressFraction(state.step),
            reducedMotion = reducedMotion,
            onBack = viewModel::back,
            onSkip = { viewModel.skip(onDone = onExit) },
        )
        AnimatedContent(
            targetState = state.step,
            modifier = Modifier.weight(1f),
            transitionSpec = {
                if (reducedMotion) {
                    fadeIn() togetherWith fadeOut()
                } else {
                    (slideInHorizontally { width -> width / 7 } + fadeIn()) togetherWith
                        (slideOutHorizontally { width -> -width / 7 } + fadeOut())
                }
            },
            label = "setupStep",
        ) { step ->
            when (OnboardingStep.fromIndex(step)) {
                OnboardingStep.WELCOME -> WelcomeStep(state, reducedMotion, viewModel::next)
                OnboardingStep.VPN_CHOICE -> VpnChoiceStep(
                    state = state,
                    reducedMotion = reducedMotion,
                    onSelect = viewModel::selectVpnChoice,
                    onRecheck = viewModel::recheckNetwork,
                    onOpenVpnSettings = { openVpnSettings(context) },
                    onContinue = viewModel::next,
                )
                OnboardingStep.NETWORK_OVERVIEW -> NetworkOverviewStep(
                    state = state,
                    onRefresh = viewModel::recheckNetwork,
                    onContinue = viewModel::next,
                )
                OnboardingStep.SHARING_APP -> SharingAppStep(state, viewModel)
                OnboardingStep.SERVER_ADDRESS -> ServerAddressStep(state, viewModel)
                OnboardingStep.CONNECTIVITY_TEST -> ConnectivityTestStep(state, viewModel)
                OnboardingStep.RESULT -> ResultStep(state, viewModel)
                OnboardingStep.FINISH -> FinishStep(state, onExit, viewModel)
            }
        }
    }
}

@Composable
private fun SetupHeader(
    step: Int,
    progress: Float,
    reducedMotion: Boolean,
    onBack: () -> Unit,
    onSkip: () -> Unit,
) {
    val animatedProgress by animateFloatAsState(
        targetValue = progress,
        animationSpec = if (reducedMotion) snap() else tween(durationMillis = 320),
        label = "setupProgress",
    )
    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (step > 0) {
                LfIconButton(
                    icon = painterResource(R.drawable.ic_arrow_back),
                    contentDescription = "Back",
                    onClick = onBack,
                    modifier = Modifier.testTag("setup_back"),
                )
                Spacer(Modifier.width(4.dp))
            }
            LfLogo(size = 28.dp)
            Spacer(Modifier.width(9.dp))
            Text(
                text = "LocalFlow setup",
                style = MaterialTheme.typography.titleMedium,
                color = LfPalette.MainText,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            LfTextButton(
                text = "Skip",
                onClick = onSkip,
                color = LfPalette.MutedText,
                modifier = Modifier.testTag("setup_skip"),
            )
        }
        Spacer(Modifier.height(8.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(4.dp)
                .clip(RoundedCornerShape(50))
                .background(LfPalette.SoftBorder),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(animatedProgress)
                    .height(4.dp)
                    .clip(RoundedCornerShape(50))
                    .background(LfPalette.Cyan),
            )
        }
        Spacer(Modifier.height(4.dp))
        Text(
            text = "Step ${step + 1} of ${OnboardingFlow.stepCount}",
            style = MaterialTheme.typography.labelSmall,
            color = LfPalette.FaintText,
        )
    }
}

@Composable
internal fun StepScaffold(
    title: String,
    subtitle: String? = null,
    scrollable: Boolean = true,
    footer: @Composable ColumnScope.() -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.headlineSmall,
            color = LfPalette.MainText,
            fontWeight = FontWeight.Bold,
        )
        if (!subtitle.isNullOrBlank()) {
            Spacer(Modifier.height(4.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = LfPalette.MutedText,
            )
        }
        Spacer(Modifier.height(10.dp))
        Column(
            modifier = if (scrollable) {
                Modifier.weight(1f).verticalScroll(rememberScrollState())
            } else {
                Modifier.weight(1f)
            },
            verticalArrangement = Arrangement.spacedBy(10.dp),
            content = content,
        )
        Spacer(Modifier.height(8.dp))
        Column(
            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            content = footer,
        )
    }
}

@Composable
internal fun StatusDot(color: Color, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .size(8.dp)
            .clip(RoundedCornerShape(50))
            .background(color),
    )
}

@Composable
internal fun StatusRow(label: String, value: String, color: Color) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        StatusDot(color)
        Spacer(Modifier.width(8.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = LfPalette.MutedText,
            modifier = Modifier.width(92.dp),
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall,
            color = LfPalette.MainText,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun WelcomeStep(state: OnboardingUiState, reducedMotion: Boolean, onStart: () -> Unit) {
    StepScaffold(
        title = "Your local network, without VPN complications.",
        subtitle = "LocalFlow helps you monitor your network, understand VPN connectivity, and troubleshoot access to devices and servers on your local Wi-Fi.",
        footer = {
            LfPrimaryButton(
                text = "Get Started",
                onClick = onStart,
                modifier = Modifier.fillMaxWidth().testTag("setup_welcome_start"),
            )
        },
    ) {
        LfCard(modifier = Modifier.fillMaxWidth()) {
            NetworkDiagram(vpnActive = state.view.vpn.vpnTransportObserved, reducedMotion = reducedMotion)
        }
        LfCard(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = "What LocalFlow does",
                style = MaterialTheme.typography.titleSmall,
                color = LfPalette.MainText,
            )
            Spacer(Modifier.height(6.dp))
            BulletLine("Observes Wi-Fi, cellular, Ethernet, and VPN connections through Android.")
            BulletLine("Tests whether a server on your network is actually reachable.")
            BulletLine("Explains results in plain language and keeps your rules and preferences saved.")
        }
        LfBanner(
            text = "LocalFlow monitors and tests connectivity. It does not automatically modify another VPN application's routing configuration.",
            kind = LfBannerKind.INFO,
            title = "Monitor Mode",
        )
    }
}

@Composable
private fun NetworkDiagram(vpnActive: Boolean, reducedMotion: Boolean) {
    val pulse = rememberPulseAlpha(reducedMotion, active = true)
    Column(
        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            DiagramNode("Phone", R.drawable.ic_nav_dashboard, LfPalette.PrimaryBlue)
            DiagramConnector()
            DiagramNode("Wi-Fi", R.drawable.ic_nav_network, LfPalette.Cyan)
            DiagramConnector()
            DiagramNode("Local server", R.drawable.ic_nav_apps, LfPalette.Success)
        }
        Spacer(Modifier.height(14.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .width(28.dp)
                    .height(1.dp)
                    .background(LfPalette.Border),
            )
            Spacer(Modifier.width(6.dp))
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(if (vpnActive) LfPalette.Purple.copy(alpha = 0.12f) else LfPalette.SurfaceAlt)
                    .border(
                        1.dp,
                        if (vpnActive) LfPalette.Purple.copy(alpha = 0.45f) else LfPalette.SoftBorder,
                        RoundedCornerShape(50),
                    )
                    .padding(horizontal = 10.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                StatusDot(if (vpnActive) LfPalette.Purple.copy(alpha = pulse) else LfPalette.FaintText)
                Spacer(Modifier.width(6.dp))
                Text(
                    text = if (vpnActive) "VPN detected · separate connection" else "VPN · optional, separate connection",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (vpnActive) LfPalette.Purple else LfPalette.MutedText,
                )
            }
        }
    }
}

@Composable
private fun DiagramNode(label: String, icon: Int, color: Color) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            modifier = Modifier
                .size(46.dp)
                .clip(RoundedCornerShape(13.dp))
                .background(LfPalette.SurfaceAlt)
                .border(1.dp, color.copy(alpha = 0.35f), RoundedCornerShape(13.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(icon),
                contentDescription = null,
                tint = color,
                modifier = Modifier.size(21.dp),
            )
        }
        Spacer(Modifier.height(5.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = LfPalette.MutedText,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun DiagramConnector() {
    Box(
        modifier = Modifier
            .padding(horizontal = 5.dp)
            .width(20.dp)
            .height(1.dp)
            .background(LfPalette.Border),
    )
}

@Composable
internal fun BulletLine(text: String) {
    Row(modifier = Modifier.padding(vertical = 2.dp), verticalAlignment = Alignment.Top) {
        Text(text = "•", color = LfPalette.Cyan, style = MaterialTheme.typography.bodySmall)
        Spacer(Modifier.width(7.dp))
        Text(text = text, style = MaterialTheme.typography.bodySmall, color = LfPalette.MutedText)
    }
}

@Composable
private fun VpnChoiceStep(
    state: OnboardingUiState,
    reducedMotion: Boolean,
    onSelect: (VpnUserChoice) -> Unit,
    onRecheck: () -> Unit,
    onOpenVpnSettings: () -> Unit,
    onContinue: () -> Unit,
) {
    val status = state.detectionStatus
    StepScaffold(
        title = "Are you using a VPN?",
        subtitle = "Your answer guides the setup. LocalFlow always checks the real Android network state separately.",
        footer = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                LfSecondaryButton(text = "Check again", onClick = onRecheck, modifier = Modifier.weight(1f))
                LfPrimaryButton(
                    text = "Continue",
                    onClick = onContinue,
                    enabled = state.canContinue,
                    modifier = Modifier.weight(1f),
                )
            }
        },
    ) {
        VpnChoiceCard(
            choice = VpnUserChoice.YES,
            selected = state.vpnChoice == VpnUserChoice.YES,
            onClick = { onSelect(VpnUserChoice.YES) },
        )
        VpnChoiceCard(
            choice = VpnUserChoice.NO,
            selected = state.vpnChoice == VpnUserChoice.NO,
            onClick = { onSelect(VpnUserChoice.NO) },
        )
        LfCard(modifier = Modifier.fillMaxWidth()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val color = when (status) {
                    VpnDetectionStatus.DETECTED -> LfPalette.Purple
                    VpnDetectionStatus.NOT_DETECTED -> LfPalette.Success
                    VpnDetectionStatus.CHECKING -> LfPalette.Cyan
                    VpnDetectionStatus.UNKNOWN -> LfPalette.Warning
                }
                StatusDot(color.copy(alpha = rememberPulseAlpha(reducedMotion, active = status == VpnDetectionStatus.CHECKING)))
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "Android network observation",
                    style = MaterialTheme.typography.titleSmall,
                    color = LfPalette.MainText,
                    modifier = Modifier.weight(1f),
                )
                LfBadge(text = status.label, color = color)
            }
            Spacer(Modifier.height(8.dp))
            Text(
                text = OnboardingFlow.vpnStatusHeadline(status, state.mismatch),
                style = MaterialTheme.typography.bodySmall,
                color = LfPalette.MutedText,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = "This status comes from Android ConnectivityManager and updates when networks change. Your selection never changes it.",
                style = MaterialTheme.typography.labelSmall,
                color = LfPalette.FaintText,
            )
            if (state.view.vpn.vpnTransportObserved) {
                Spacer(Modifier.height(6.dp))
                LfInfoRow("VPN network", "${state.view.vpn.vpnNetworkCount} observed · ${state.view.vpn.defaultTransportLabel}")
            }
        }
        when (state.mismatch) {
            VpnMismatch.CLAIMED_YES_BUT_NOT_DETECTED -> LfBanner(
                text = "Android currently reports no VPN transport. If your VPN is running in another profile or is split-tunneled, LocalFlow may not see it. Open your VPN app, connect it, and check again.",
                kind = LfBannerKind.WARNING,
                title = "Selection and network state differ",
                actionLabel = "Open VPN settings",
                onAction = onOpenVpnSettings,
            )
            VpnMismatch.CLAIMED_NO_BUT_DETECTED -> LfBanner(
                text = "A VPN transport is active even though you selected that you do not use one. You can continue without disconnecting it; LocalFlow will simply report what it observes.",
                kind = LfBannerKind.INFO,
                title = "A VPN was detected",
                actionLabel = "Open VPN settings",
                onAction = onOpenVpnSettings,
            )
            VpnMismatch.NONE -> Unit
        }
        Text(
            text = "LocalFlow never controls another VPN application. Your selection is a preference; the detected state is always reported separately.",
            style = MaterialTheme.typography.labelSmall,
            color = LfPalette.FaintText,
        )
    }
}

@Composable
private fun VpnChoiceCard(choice: VpnUserChoice, selected: Boolean, onClick: () -> Unit) {
    LfCard(
        modifier = Modifier.fillMaxWidth().testTag("setup_vpn_${choice.wire.lowercase()}"),
        onClick = onClick,
        highlighted = selected,
        padding = androidx.compose.foundation.layout.PaddingValues(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(20.dp)
                    .clip(RoundedCornerShape(50))
                    .border(
                        width = if (selected) 0.dp else 1.5.dp,
                        color = if (selected) Color.Transparent else LfPalette.Border,
                        shape = RoundedCornerShape(50),
                    )
                    .background(if (selected) LfPalette.PrimaryBlue.copy(alpha = 0.18f) else Color.Transparent),
                contentAlignment = Alignment.Center,
            ) {
                if (selected) {
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .clip(RoundedCornerShape(50))
                            .background(LfPalette.PrimaryBlue),
                    )
                }
            }
            Spacer(Modifier.width(11.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = choice.title,
                    style = MaterialTheme.typography.titleSmall,
                    color = if (selected) LfPalette.MainText else LfPalette.MainText.copy(alpha = 0.9f),
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    text = choice.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = LfPalette.MutedText,
                )
            }
        }
    }
}

@Composable
private fun NetworkOverviewStep(state: OnboardingUiState, onRefresh: () -> Unit, onContinue: () -> Unit) {
    val snapshot = state.view.network
    val networks = snapshot.networks
    val wifi = networks.firstOrNull { it.transports.contains(NetworkTransport.WIFI) }
    val cellular = networks.firstOrNull { it.transports.contains(NetworkTransport.CELLULAR) }
    val ethernet = networks.firstOrNull { it.transports.contains(NetworkTransport.ETHERNET) }
    val default = snapshot.defaultNetwork
    val physical = snapshot.primaryPhysicalNetwork
    val vpnObserved = state.view.vpn.vpnTransportObserved
    StepScaffold(
        title = "Let's check your connection.",
        subtitle = "These values come from Android, not from LocalFlow assumptions.",
        footer = {
            LfPrimaryButton(text = "Continue", onClick = onContinue, modifier = Modifier.fillMaxWidth())
        },
    ) {
        if (!snapshot.isObserved) {
            LfBanner(
                text = "LocalFlow is waiting for the first Android ConnectivityManager callback. Network information appears here as soon as it is available.",
                kind = LfBannerKind.INFO,
            )
        }
        snapshot.error?.let { error ->
            LfBanner(text = error, kind = LfBannerKind.WARNING, title = "Network observation notice")
        }
        LfCard(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = "Connection summary",
                style = MaterialTheme.typography.titleSmall,
                color = LfPalette.MainText,
            )
            Spacer(Modifier.height(8.dp))
            StatusRow(
                label = "Wi-Fi",
                value = if (wifi != null) "Connected${wifi.interfaceName?.let { " · $it" } ?: ""}" else "Not connected",
                color = if (wifi != null) LfPalette.Success else LfPalette.FaintText,
            )
            if (cellular != null) {
                StatusRow(label = "Mobile data", value = "Connected · ${cellular.interfaceName ?: "interface not reported"}", color = LfPalette.Success)
            }
            if (ethernet != null) {
                StatusRow(label = "Ethernet", value = "Connected · ${ethernet.interfaceName ?: "interface not reported"}", color = LfPalette.Success)
            }
            StatusRow(
                label = "VPN",
                value = if (vpnObserved) "Detected · ${state.view.vpn.vpnNetworkCount} network(s)" else "Not detected",
                color = if (vpnObserved) LfPalette.Purple else LfPalette.FaintText,
            )
            StatusRow(
                label = "Internet",
                value = when {
                    default == null -> "No default network"
                    default.capabilities.internet -> "Available"
                    else -> "Not reported by Android"
                },
                color = if (default?.capabilities?.internet == true) LfPalette.Success else LfPalette.Warning,
            )
            StatusRow(
                label = "Validated",
                value = if (default?.capabilities?.validated == true) "Android validated connectivity" else "Not validated / not reported",
                color = if (default?.capabilities?.validated == true) LfPalette.Success else LfPalette.FaintText,
            )
            StatusRow(
                label = "Local network",
                value = if (physical != null) "Available through ${physical.transport.label}" else "No physical network observed",
                color = if (physical != null) LfPalette.Success else LfPalette.Warning,
            )
        }
        LfCard(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = "Local network details",
                style = MaterialTheme.typography.titleSmall,
                color = LfPalette.MainText,
            )
            Spacer(Modifier.height(6.dp))
            LfInfoRow("Active network", default?.label ?: "Not reported")
            LfInfoRow("Local IPv4", physical?.primaryIpv4 ?: default?.primaryIpv4 ?: "Not reported", monospace = true)
            LfInfoRow("Gateway", physical?.defaultGateway ?: default?.defaultGateway ?: "Not reported", monospace = true)
            LfInfoRow(
                "DNS",
                physical?.dnsServers?.joinToString(", ")?.takeIf { it.isNotBlank() }
                    ?: default?.dnsServers?.joinToString(", ")?.takeIf { it.isNotBlank() }
                    ?: "Not reported",
                monospace = true,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = "Android hides some fields (for example SSID or other apps' traffic) from ordinary apps. LocalFlow shows \"Not reported\" instead of inventing values.",
                style = MaterialTheme.typography.labelSmall,
                color = LfPalette.FaintText,
            )
        }
        LfSecondaryButton(text = "Refresh network information", onClick = onRefresh, modifier = Modifier.fillMaxWidth())
    }
}

@Composable
private fun rememberPulseAlpha(reducedMotion: Boolean, active: Boolean): Float {
    val transition = rememberInfiniteTransition(label = "pulse")
    val animated by transition.animateFloat(
        initialValue = 1f,
        targetValue = 0.35f,
        animationSpec = infiniteRepeatable(tween(durationMillis = 900), RepeatMode.Reverse),
        label = "pulseAlpha",
    )
    return if (reducedMotion || !active) 1f else animated
}

@Composable
internal fun rememberReducedMotion(): Boolean {
    val context = LocalContext.current
    return remember(context) {
        Settings.Global.getFloat(
            context.contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE,
            1f,
        ) == 0f
    }
}

internal fun openVpnSettings(context: Context) {
    val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
        Intent(Settings.ACTION_VPN_SETTINGS)
    } else {
        Intent(Settings.ACTION_SETTINGS)
    }
    runCatching { context.startActivity(intent) }
        .onFailure { runCatching { context.startActivity(Intent(Settings.ACTION_SETTINGS)) } }
}

internal fun openWifiSettings(context: Context) {
    runCatching { context.startActivity(Intent(Settings.ACTION_WIFI_SETTINGS)) }
        .onFailure { runCatching { context.startActivity(Intent(Settings.ACTION_SETTINGS)) } }
}

internal fun openAppDetails(context: Context, packageName: String) {
    runCatching {
        context.startActivity(
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = android.net.Uri.fromParts("package", packageName, null)
            },
        )
    }
}
