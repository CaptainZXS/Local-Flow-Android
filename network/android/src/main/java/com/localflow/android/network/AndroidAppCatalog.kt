package com.localflow.android.network

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Build
import android.util.Log
import android.util.LruCache
import androidx.core.content.ContextCompat
import androidx.core.content.pm.PackageInfoCompat
import androidx.core.graphics.createBitmap
import com.localflow.android.common.EngineResult
import com.localflow.android.common.LocalFlowError
import com.localflow.android.data.di.IoDispatcher
import com.localflow.android.data.platform.AppCatalog
import com.localflow.android.model.CatalogSnapshot
import com.localflow.android.model.CatalogSummary
import com.localflow.android.model.InstalledApp
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * PackageManager-backed application catalog limited by Android package visibility.
 * Discovery uses a launcher intent query; QUERY_ALL_PACKAGES is intentionally not requested.
 */
@Singleton
class AndroidAppCatalog @Inject constructor(
    @ApplicationContext private val context: Context,
    @IoDispatcher private val io: CoroutineDispatcher,
) : AppCatalog {
    private val packageManager: PackageManager = context.packageManager
    private val ownPackageName: String = context.packageName
    private val scope = CoroutineScope(SupervisorJob() + io)
    private val lock = Any()
    private var started = false
    private var refreshJob: Job? = null
    private val iconCache = LruCache<String, Bitmap>(96)

    private val _snapshot = MutableStateFlow(CatalogSnapshot(isLoading = true, visibilityMode = VISIBILITY_MODE))
    override val snapshot: StateFlow<CatalogSnapshot> = _snapshot.asStateFlow()
    override val visibilityMode: String = VISIBILITY_MODE

    private val packageReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_PACKAGE_ADDED,
                Intent.ACTION_PACKAGE_REMOVED,
                Intent.ACTION_PACKAGE_REPLACED,
                Intent.ACTION_PACKAGE_CHANGED,
                Intent.ACTION_PACKAGE_FULLY_REMOVED,
                -> requestDebouncedRefresh()
            }
        }
    }

    override fun start() {
        synchronized(lock) {
            if (started) return
            started = true
        }
        registerPackageReceiver()
        scope.launch { refresh() }
    }

    override fun close() {
        synchronized(lock) {
            if (!started) return
            started = false
            refreshJob?.cancel()
            refreshJob = null
        }
        runCatching { context.unregisterReceiver(packageReceiver) }
            .onFailure { Log.w(TAG, "Could not unregister package receiver", it) }
    }

    override suspend fun refresh(): EngineResult<CatalogSummary> = withContext(io) {
        try {
            val entries = queryLauncherApps()
            val summary = CatalogSummary(
                visibleCount = entries.size,
                launchableCount = entries.size,
                systemCount = entries.count { it.isSystemApp },
                warnings = listOf(
                    "Only launcher-visible applications are listed. Android package visibility limits discovery; " +
                        "LocalFlow does not request QUERY_ALL_PACKAGES.",
                ),
            )
            _snapshot.value = CatalogSnapshot(
                entries = entries,
                refreshedAtEpochMs = System.currentTimeMillis(),
                isLoading = false,
                visibilityMode = VISIBILITY_MODE,
                warnings = summary.warnings,
                lastError = null,
            )
            EngineResult.Success(summary)
        } catch (error: Exception) {
            Log.w(TAG, "Installed application discovery failed", error)
            val message = "LocalFlow could not list installed applications: ${error.javaClass.simpleName}."
            _snapshot.value = _snapshot.value.copy(
                isLoading = false,
                lastError = message,
                refreshedAtEpochMs = System.currentTimeMillis(),
            )
            EngineResult.Failure(LocalFlowError.Unexpected(message, error.message))
        }
    }

    override suspend fun lookupInstalled(packageName: String): InstalledApp? = withContext(io) {
        try {
            val info = getPackageInfoCompat(packageName)
            val appInfo = info.applicationInfo ?: return@withContext null
            val label = appInfo.loadLabel(packageManager)?.toString()?.takeIf { it.isNotBlank() } ?: packageName
            InstalledApp(
                packageName = packageName,
                label = label,
                versionName = info.versionName,
                versionCode = PackageInfoCompat.getLongVersionCode(info),
                lastUpdateTime = info.lastUpdateTime,
                isSystemApp = isSystemApp(appInfo),
                isLaunchable = try {
                    packageManager.getLaunchIntentForPackage(packageName) != null
                } catch (_: Exception) {
                    false
                },
            )
        } catch (_: PackageManager.NameNotFoundException) {
            null
        } catch (error: Exception) {
            Log.w(TAG, "Could not inspect package $packageName", error)
            null
        }
    }

    override suspend fun loadIcon(packageName: String): Bitmap? = withContext(io) {
        iconCache.get(packageName)?.let { return@withContext it }
        try {
            val drawable = packageManager.getApplicationIcon(packageName)
            val size = 96
            val bitmap = createBitmap(size, size)
            val canvas = Canvas(bitmap)
            drawable.setBounds(0, 0, size, size)
            drawable.draw(canvas)
            iconCache.put(packageName, bitmap)
            bitmap
        } catch (_: Exception) {
            null
        }
    }

    private fun requestDebouncedRefresh() {
        synchronized(lock) {
            if (!started) return
            iconCache.evictAll()
            refreshJob?.cancel()
            refreshJob = scope.launch {
                delay(600)
                refresh()
            }
        }
    }

    private fun registerPackageReceiver() {
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addAction(Intent.ACTION_PACKAGE_REPLACED)
            addAction(Intent.ACTION_PACKAGE_CHANGED)
            addAction(Intent.ACTION_PACKAGE_FULLY_REMOVED)
            addDataScheme("package")
        }
        try {
            ContextCompat.registerReceiver(
                context,
                packageReceiver,
                filter,
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
        } catch (error: Exception) {
            Log.w(TAG, "Could not register package change receiver", error)
        }
    }

    private fun queryLauncherApps(): List<InstalledApp> {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolveInfos: List<ResolveInfo> = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            packageManager.queryIntentActivities(
                intent,
                PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_ALL.toLong()),
            )
        } else {
            @Suppress("DEPRECATION")
            packageManager.queryIntentActivities(intent, PackageManager.MATCH_ALL)
        }
        val seen = LinkedHashMap<String, InstalledApp>()
        resolveInfos.forEach { resolveInfo ->
            val activityInfo = resolveInfo.activityInfo ?: return@forEach
            val packageName = activityInfo.packageName ?: return@forEach
            if (packageName == ownPackageName) return@forEach
            if (seen.containsKey(packageName)) return@forEach
            val appInfo = activityInfo.applicationInfo ?: return@forEach
            try {
                val packageInfo = getPackageInfoCompat(packageName)
                val label = (runCatching { resolveInfo.loadLabel(packageManager)?.toString() }.getOrNull()
                    ?: runCatching { appInfo.loadLabel(packageManager)?.toString() }.getOrNull()
                    ?: packageName).ifBlank { packageName }
                seen[packageName] = InstalledApp(
                    packageName = packageName,
                    label = label,
                    versionName = packageInfo.versionName,
                    versionCode = PackageInfoCompat.getLongVersionCode(packageInfo),
                    lastUpdateTime = packageInfo.lastUpdateTime,
                    isSystemApp = isSystemApp(appInfo),
                    isLaunchable = true,
                )
            } catch (error: PackageManager.NameNotFoundException) {
                Log.w(TAG, "Package disappeared during catalog refresh: $packageName")
            } catch (error: Exception) {
                Log.w(TAG, "Skipping package $packageName during catalog refresh", error)
            }
        }
        return seen.values.sortedWith(
            compareBy<InstalledApp> { it.label.lowercase() }.thenBy { it.packageName },
        )
    }

    private fun getPackageInfoCompat(packageName: String): android.content.pm.PackageInfo =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            packageManager.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            packageManager.getPackageInfo(packageName, 0)
        }

    private fun isSystemApp(appInfo: ApplicationInfo): Boolean =
        (appInfo.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0

    private companion object {
        const val TAG = "LocalFlowCatalog"
        const val VISIBILITY_MODE = "launcher_query"
    }
}
