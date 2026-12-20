package com.localflow.android

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.localflow.android.designsystem.LfLogo
import com.localflow.android.designsystem.LfPalette
import com.localflow.android.designsystem.LocalLfSnackbarHostState
import com.localflow.android.designsystem.R
import com.localflow.android.domain.LocalFlowEngine
import com.localflow.android.feature.apps.AppPolicyDetailsScreen
import com.localflow.android.feature.apps.AppsScreen
import com.localflow.android.feature.dashboard.DashboardScreen
import com.localflow.android.feature.diagnostics.DiagnosticsScreen
import com.localflow.android.feature.network.NetworkScreen
import com.localflow.android.feature.onboarding.OnboardingScreen
import com.localflow.android.feature.rules.RulesScreen
import com.localflow.android.feature.settings.SettingsScreen
import com.localflow.android.model.UiMessageKind
import com.localflow.android.model.VpnRuntimeSnapshot
import com.localflow.android.model.VpnSessionState

object Routes {
    const val DASHBOARD = "dashboard"
    const val RULES = "rules?new={new}"
    const val RULES_BASE = "rules?new=false"
    const val APPS = "apps"
    const val APP_POLICY_DETAILS = "app-policy/{ruleId}"
    const val NETWORK = "network"
    const val VPN = "vpn"
    const val DIAGNOSTICS = "diagnostics?host={host}&port={port}&ruleId={ruleId}"
    const val DIAGNOSTICS_BASE = "diagnostics?host=&port=&ruleId="
    const val SETTINGS = "settings"

    fun diagnosticsRoute(host: String = "", port: Int? = null, ruleId: String? = null): String =
        "diagnostics?host=${Uri.encode(host)}&port=${port?.toString().orEmpty()}&ruleId=${Uri.encode(ruleId.orEmpty())}"

    fun appPolicyDetailsRoute(ruleId: String): String = "app-policy/${Uri.encode(ruleId)}"
}

data class LfNavItem(
    val key: String,
    val route: String,
    val label: String,
    val compactLabel: String,
    val iconRes: Int,
)

val TopLevelNavItems = listOf(
    LfNavItem("dashboard", Routes.DASHBOARD, "Dashboard", "Dashboard", R.drawable.ic_nav_dashboard),
    LfNavItem("rules", Routes.RULES_BASE, "IP Rules", "IP Rules", R.drawable.ic_nav_rules),
    LfNavItem("apps", Routes.APPS, "App Selection", "Apps", R.drawable.ic_nav_apps),
    LfNavItem("network", Routes.NETWORK, "Network Adapters", "Network", R.drawable.ic_nav_network),
    LfNavItem("vpn", Routes.VPN, "VPN Detection", "VPN", R.drawable.ic_nav_vpn),
    LfNavItem("diagnostics", Routes.DIAGNOSTICS_BASE, "Diagnostics", "Diagnostics", R.drawable.ic_nav_diagnostics),
    LfNavItem("settings", Routes.SETTINGS, "Settings", "Settings", R.drawable.ic_nav_settings),
)

private val CompactNavKeys = listOf("dashboard", "rules", "apps", "network", "diagnostics", "settings")

private fun isNavKeySelected(currentRoute: String?, key: String): Boolean = when (key) {
    "dashboard" -> currentRoute == Routes.DASHBOARD
    "rules" -> currentRoute == Routes.RULES || currentRoute == Routes.RULES_BASE
    "apps" -> currentRoute == Routes.APPS || currentRoute == Routes.APP_POLICY_DETAILS
    "network" -> currentRoute == Routes.NETWORK
    "vpn" -> currentRoute == Routes.VPN
    "diagnostics" -> currentRoute?.startsWith("diagnostics") == true
    "settings" -> currentRoute == Routes.SETTINGS
    else -> false
}

@Composable
fun LocalFlowApp(engine: LocalFlowEngine) {
    val context = LocalContext.current
    val navController = rememberNavController()
    val snackbarHostState = remember { SnackbarHostState() }
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route
    val engineView by engine.view.collectAsStateWithLifecycle()

    // First launch opens the guided setup once per process; Settings can reopen any step later.
    var setupOpen by rememberSaveable { mutableStateOf(false) }
    var setupRequestedStep by rememberSaveable { mutableStateOf(-1) }
    var autoSetupChecked by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(
        engineView.onboarding.isLoaded,
        engineView.onboarding.completed,
        engineView.onboarding.skipped,
    ) {
        if (!autoSetupChecked &&
            engineView.onboarding.isLoaded &&
            !engineView.onboarding.completed &&
            !engineView.onboarding.skipped
        ) {
            autoSetupChecked = true
            setupRequestedStep = -1
            setupOpen = true
        }
    }
    fun openSetup(step: Int) {
        setupRequestedStep = step
        setupOpen = true
    }

    var notificationsGranted by remember { mutableStateOf(NotificationHelper.hasNotificationPermission(context)) }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        notificationsGranted = granted
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                notificationsGranted = NotificationHelper.hasNotificationPermission(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(engine) {
        engine.messages.collect { message ->
            snackbarHostState.showSnackbar(
                message = message.text,
                duration = if (message.kind == UiMessageKind.ERROR) SnackbarDuration.Long else SnackbarDuration.Short,
            )
        }
    }

    fun navigateTopLevel(route: String) {
        navController.navigate(route) {
            popUpTo(navController.graph.findStartDestination().id) {
                saveState = true
            }
            launchSingleTop = true
            restoreState = true
        }
    }

    fun openDiagnostics(host: String = "", port: Int? = null, ruleId: String? = null) {
        navController.navigate(Routes.diagnosticsRoute(host, port, ruleId))
    }

    fun requestNotifications() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            notificationsGranted = true
        }
    }

    fun openNotificationSettings() {
        val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
            putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            context.startActivity(intent)
        } catch (error: ActivityNotFoundException) {
            try {
                context.startActivity(
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                        data = Uri.fromParts("package", context.packageName, null)
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    },
                )
            } catch (_: ActivityNotFoundException) {
                // No system settings activity is available on this device image.
            }
        }
    }

    val widthDp = LocalConfiguration.current.screenWidthDp
    val expanded = widthDp >= 1000
    val medium = widthDp >= 600

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(LfPalette.Background),
    ) {
        CompositionLocalProvider(LocalLfSnackbarHostState provides snackbarHostState) {
            if (setupOpen) {
                OnboardingScreen(
                    startStep = setupRequestedStep.takeIf { it >= 0 },
                    onExit = { setupOpen = false },
                )
            } else if (medium) {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .windowInsetsPadding(WindowInsets.safeDrawing),
                ) {
                    if (expanded) {
                        ExpandedSidebar(
                            currentRoute = currentRoute,
                            vpnRuntime = engineView.vpnRuntime,
                            operatingMode = engineView.operatingMode,
                            onSelect = { item -> navigateTopLevel(item.route) },
                        )
                    } else {
                        MediumRail(
                            currentRoute = currentRoute,
                            vpnRuntime = engineView.vpnRuntime,
                            operatingMode = engineView.operatingMode,
                            onSelect = { item -> navigateTopLevel(item.route) },
                        )
                    }
                    AppContent(
                        navController = navController,
                        engine = engine,
                        snackbarHostState = snackbarHostState,
                        notificationsGranted = notificationsGranted,
                        onRequestNotificationPermission = ::requestNotifications,
                        onOpenNotificationSettings = ::openNotificationSettings,
                        onOpenDiagnostics = { host, port, ruleId -> openDiagnostics(host, port, ruleId) },
                        onOpenSetup = ::openSetup,
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                    )
                }
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .windowInsetsPadding(WindowInsets.safeDrawing),
                ) {
                    AppContent(
                        navController = navController,
                        engine = engine,
                        snackbarHostState = snackbarHostState,
                        notificationsGranted = notificationsGranted,
                        onRequestNotificationPermission = ::requestNotifications,
                        onOpenNotificationSettings = ::openNotificationSettings,
                        onOpenDiagnostics = { host, port, ruleId -> openDiagnostics(host, port, ruleId) },
                        onOpenSetup = ::openSetup,
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                    )
                    CompactBottomBar(
                        currentRoute = currentRoute,
                        onSelect = { item -> navigateTopLevel(item.route) },
                    )
                }
            }
        }
    }
}

@Composable
private fun AppContent(
    navController: androidx.navigation.NavHostController,
    engine: LocalFlowEngine,
    snackbarHostState: SnackbarHostState,
    notificationsGranted: Boolean,
    onRequestNotificationPermission: () -> Unit,
    onOpenNotificationSettings: () -> Unit,
    onOpenDiagnostics: (String, Int?, String?) -> Unit,
    onOpenSetup: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(modifier = modifier) {
        NavHost(
            navController = navController,
            startDestination = Routes.DASHBOARD,
            modifier = Modifier.fillMaxSize(),
        ) {
            composable(Routes.DASHBOARD) {
                DashboardScreen(
                    onOpenRules = { navController.navigate(Routes.RULES_BASE) },
                    onAddIpRule = {
                        navController.navigate("rules?new=true") { launchSingleTop = true }
                    },
                    onOpenApps = { navController.navigate(Routes.APPS) { launchSingleTop = true } },
                    onOpenNetwork = { navController.navigate(Routes.NETWORK) { launchSingleTop = true } },
                    onOpenVpn = { navController.navigate(Routes.VPN) { launchSingleTop = true } },
                    onOpenDiagnostics = { navController.navigate(Routes.DIAGNOSTICS_BASE) { launchSingleTop = true } },
                    onOpenSettings = { navController.navigate(Routes.SETTINGS) { launchSingleTop = true } },
                    onOpenSetup = onOpenSetup,
                )
            }
            composable(
                route = Routes.RULES,
                arguments = listOf(
                    navArgument("new") {
                        type = NavType.StringType
                        defaultValue = "false"
                    },
                ),
            ) { entry ->
                val openNew = entry.arguments?.getString("new")?.toBoolean() == true
                RulesScreen(
                    openAddOnStart = openNew,
                    onDiagnose = { host, port, ruleId -> onOpenDiagnostics(host, port, ruleId) },
                )
            }
            composable(Routes.APPS) {
                AppsScreen(
                    onOpenDetails = { ruleId ->
                        navController.navigate(Routes.appPolicyDetailsRoute(ruleId)) { launchSingleTop = true }
                    },
                )
            }
            composable(
                route = Routes.APP_POLICY_DETAILS,
                arguments = listOf(
                    navArgument("ruleId") {
                        type = NavType.StringType
                    },
                ),
            ) { entry ->
                AppPolicyDetailsScreen(
                    ruleId = entry.arguments?.getString("ruleId").orEmpty(),
                    onBack = { navController.popBackStack() },
                )
            }
            composable(Routes.NETWORK) {
                NetworkScreen(
                    selectedTab = 0,
                    onTabSelected = { tab ->
                        if (tab == 1) {
                            navController.navigate(Routes.VPN) {
                                popUpTo(Routes.NETWORK) { inclusive = true }
                                launchSingleTop = true
                            }
                        }
                    },
                )
            }
            composable(Routes.VPN) {
                NetworkScreen(
                    selectedTab = 1,
                    onTabSelected = { tab ->
                        if (tab == 0) {
                            navController.navigate(Routes.NETWORK) {
                                popUpTo(Routes.VPN) { inclusive = true }
                                launchSingleTop = true
                            }
                        }
                    },
                )
            }
            composable(
                route = Routes.DIAGNOSTICS,
                arguments = listOf(
                    navArgument("host") {
                        type = NavType.StringType
                        defaultValue = ""
                    },
                    navArgument("port") {
                        type = NavType.StringType
                        defaultValue = ""
                    },
                    navArgument("ruleId") {
                        type = NavType.StringType
                        defaultValue = ""
                    },
                ),
            ) {
                DiagnosticsScreen()
            }
            composable(Routes.SETTINGS) {
                SettingsScreen(
                    appVersion = BuildConfig.VERSION_NAME,
                    notificationsGranted = notificationsGranted,
                    onRequestNotificationPermission = onRequestNotificationPermission,
                    onOpenNotificationSettings = onOpenNotificationSettings,
                    onOpenSetup = onOpenSetup,
                )
            }
        }
        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(12.dp),
        ) { data ->
            Snackbar(
                snackbarData = data,
                shape = RoundedCornerShape(12.dp),
                containerColor = LfPalette.SurfaceAlt,
                contentColor = LfPalette.MainText,
                actionColor = LfPalette.Cyan,
            )
        }
    }
}

@Composable
private fun ExpandedSidebar(
    currentRoute: String?,
    vpnRuntime: VpnRuntimeSnapshot,
    operatingMode: com.localflow.android.model.OperatingMode,
    onSelect: (LfNavItem) -> Unit,
) {
    Column(
        modifier = Modifier
            .width(262.dp)
            .fillMaxHeight()
            .background(LfPalette.Sidebar)
            .border(width = 0.dp, color = Color.Transparent)
            .padding(horizontal = 0.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxHeight()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 14.dp, vertical = 16.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                LfLogo(size = 38.dp)
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "LocalFlow",
                        style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                        color = LfPalette.MainText,
                    )
                    Text(
                        text = when {
                            vpnRuntime.session.isActive -> "LocalFlow VPN · ${vpnRuntime.sessionLabel}"
                            operatingMode == com.localflow.android.model.OperatingMode.LOCALFLOW_VPN -> "LocalFlow VPN Mode · idle"
                            else -> "Monitor Mode"
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = when {
                            vpnRuntime.session == VpnSessionState.ESTABLISHED -> LfPalette.Success
                            vpnRuntime.session.isActive -> LfPalette.Cyan
                            operatingMode == com.localflow.android.model.OperatingMode.LOCALFLOW_VPN -> LfPalette.Purple
                            else -> LfPalette.Cyan
                        },
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(
                text = "VPN-INDEPENDENT LOCAL NETWORK MANAGER",
                style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 0.7.sp),
                color = LfPalette.FaintText,
            )
            Spacer(Modifier.height(18.dp))
            Column(
                modifier = Modifier.selectableGroup(),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                TopLevelNavItems.forEach { item ->
                    val selected = isNavKeySelected(currentRoute, item.key)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(46.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (selected) LfPalette.Hover else Color.Transparent)
                            .selectable(
                                selected = selected,
                                onClick = { onSelect(item) },
                                role = Role.Tab,
                            )
                            .testTag("nav_drawer_${item.key}")
                            .padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            painter = painterResource(item.iconRes),
                            contentDescription = null,
                            tint = if (selected) LfPalette.PrimaryBlue else LfPalette.MutedText,
                            modifier = Modifier.size(20.dp),
                        )
                        Spacer(Modifier.width(12.dp))
                        Text(
                            text = item.label,
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (selected) LfPalette.MainText else LfPalette.MutedText,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                            modifier = Modifier.weight(1f),
                        )
                        if (selected) {
                            Box(
                                modifier = Modifier
                                    .width(4.dp)
                                    .height(18.dp)
                                    .clip(RoundedCornerShape(2.dp))
                                    .background(LfPalette.PrimaryBlue),
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(18.dp))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(LfPalette.Surface)
                    .border(1.dp, LfPalette.SoftBorder, RoundedCornerShape(12.dp))
                    .padding(12.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(
                                when {
                                    vpnRuntime.session == VpnSessionState.ESTABLISHED -> LfPalette.Success
                                    vpnRuntime.session.isActive -> LfPalette.Cyan
                                    operatingMode == com.localflow.android.model.OperatingMode.LOCALFLOW_VPN -> LfPalette.Purple
                                    else -> LfPalette.Cyan
                                },
                            ),
                    )
                    Spacer(Modifier.width(7.dp))
                    Text(
                        text = when {
                            vpnRuntime.session.isActive -> "LocalFlow VPN · ${vpnRuntime.sessionLabel}"
                            operatingMode == com.localflow.android.model.OperatingMode.LOCALFLOW_VPN -> "LocalFlow VPN Mode · not connected"
                            else -> "Monitor Mode"
                        },
                        style = MaterialTheme.typography.titleSmall,
                        color = LfPalette.MainText,
                    )
                }
                Spacer(Modifier.height(5.dp))
                Text(
                    text = when {
                        vpnRuntime.session.isActive ->
                            "WireGuard upstream: ${vpnRuntime.upstreamLabel}. Android enforces the interface app list; LocalFlow does not verify per-app packets."
                        operatingMode == com.localflow.android.model.OperatingMode.LOCALFLOW_VPN ->
                            "Profile ${if (vpnRuntime.profileConfigured) "configured" else "not configured"}. No tunnel runs until Connect and Android VPN consent."
                        else ->
                            "No VPN service, no consent request. Rules stay configuration; diagnostics test real sockets."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = LfPalette.MutedText,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "v${BuildConfig.VERSION_NAME}",
                    style = MaterialTheme.typography.labelSmall,
                    color = LfPalette.FaintText,
                )
            }
        }
    }
}

@Composable
private fun MediumRail(
    currentRoute: String?,
    vpnRuntime: VpnRuntimeSnapshot,
    operatingMode: com.localflow.android.model.OperatingMode,
    onSelect: (LfNavItem) -> Unit,
) {
    Row(modifier = Modifier.width(92.dp).fillMaxHeight().background(LfPalette.Sidebar)) {
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .verticalScroll(rememberScrollState())
                .padding(vertical = 12.dp, horizontal = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            LfLogo(size = 34.dp)
            Spacer(Modifier.height(4.dp))
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(
                        when {
                            vpnRuntime.session == VpnSessionState.ESTABLISHED -> LfPalette.Success
                            vpnRuntime.session.isActive -> LfPalette.Cyan
                            operatingMode == com.localflow.android.model.OperatingMode.LOCALFLOW_VPN -> LfPalette.Purple
                            else -> LfPalette.Cyan
                        },
                    ),
            )
            Spacer(Modifier.height(6.dp))
            Column(
                modifier = Modifier.selectableGroup(),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                TopLevelNavItems.forEach { item ->
                    val selected = isNavKeySelected(currentRoute, item.key)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(11.dp))
                            .background(if (selected) LfPalette.Hover else Color.Transparent)
                            .selectable(
                                selected = selected,
                                onClick = { onSelect(item) },
                                role = Role.Tab,
                            )
                            .testTag("nav_rail_${item.key}")
                            .padding(vertical = 7.dp, horizontal = 2.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Icon(
                            painter = painterResource(item.iconRes),
                            contentDescription = null,
                            tint = if (selected) LfPalette.PrimaryBlue else LfPalette.MutedText,
                            modifier = Modifier.size(21.dp),
                        )
                        Spacer(Modifier.height(3.dp))
                        Text(
                            text = item.label,
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp, lineHeight = 11.sp),
                            color = if (selected) LfPalette.MainText else LfPalette.MutedText,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                            textAlign = TextAlign.Center,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
        Box(
            modifier = Modifier
                .width(1.dp)
                .fillMaxHeight()
                .background(LfPalette.SoftBorder),
        )
    }
}

@Composable
private fun CompactBottomBar(
    currentRoute: String?,
    onSelect: (LfNavItem) -> Unit,
) {
    val items = CompactNavKeys.mapNotNull { key -> TopLevelNavItems.firstOrNull { it.key == key } }
    Column(modifier = Modifier.fillMaxWidth().background(LfPalette.Sidebar)) {
        Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(LfPalette.SoftBorder))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .selectableGroup()
                .padding(horizontal = 2.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            items.forEach { item ->
                val selected = when (item.key) {
                    "network" -> isNavKeySelected(currentRoute, "network") || isNavKeySelected(currentRoute, "vpn")
                    else -> isNavKeySelected(currentRoute, item.key)
                }
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(10.dp))
                        .selectable(
                            selected = selected,
                            onClick = {
                                onSelect(
                                    if (item.key == "network" && currentRoute == Routes.VPN) {
                                        TopLevelNavItems.first { it.key == "network" }
                                    } else {
                                        item
                                    },
                                )
                            },
                            role = Role.Tab,
                        )
                        .testTag("nav_bottom_${item.key}")
                        .padding(vertical = 4.dp, horizontal = 2.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(9.dp))
                            .background(if (selected) LfPalette.Hover else Color.Transparent)
                            .padding(horizontal = 13.dp, vertical = 3.dp),
                    ) {
                        Icon(
                            painter = painterResource(item.iconRes),
                            contentDescription = null,
                            tint = if (selected) LfPalette.PrimaryBlue else LfPalette.MutedText,
                            modifier = Modifier.size(21.dp),
                        )
                    }
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = item.compactLabel,
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, lineHeight = 12.sp),
                        color = if (selected) LfPalette.MainText else LfPalette.MutedText,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}
