package io.github.adkimsm.cirno.ui.core.utils

import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.drawable.Drawable
import android.os.Process
import android.os.SystemClock
import android.util.Log
import android.util.LruCache
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import io.github.adkimsm.cirno.GlobalVars
import io.github.adkimsm.cirno.configs.checkers.AppConfigs
import io.github.adkimsm.cirno.configs.settings.GlobalSettings
import io.github.adkimsm.cirno.entity.AppItem
import io.github.adkimsm.cirno.provide.BatteryOptimizationBinder
import io.github.adkimsm.cirno.provide.BatteryOptimizationBinderFacade
import io.github.adkimsm.cirno.utils.PKGUtils
import java.io.File
import java.util.Locale

private const val METADATA_PROGRESS_BATCH_SIZE = 30

internal data class MetadataLoadCandidate(
    val key: String,
    val packageName: String,
    val userId: Int,
    val likelySystem: Boolean?,
    val configPriority: Int,
)

internal fun orderMetadataLoadCandidates(
    candidates: List<MetadataLoadCandidate>,
    preferSystem: Boolean,
): List<MetadataLoadCandidate> = candidates.sortedWith(
    compareBy<MetadataLoadCandidate> { it.likelySystem != null && it.likelySystem != preferSystem }
        .thenBy { it.configPriority }
        .thenBy { it.packageName }
        .thenBy { it.userId },
)

/** Access load() from the single AppListViewModel loader; event callbacks only mark dirty keys. */
object AppListRepository {
    private data class Metadata(
        val name: String,
        val info: ApplicationInfo?,
        val system: Boolean,
        val apkModified: Long,
    )
    private data class IconKey(val packageName: String, val userId: Int, val info: ApplicationInfo)
    private val icons = LruCache<IconKey, Drawable>(128)
    private val lock = Any()
    private val metadata = HashMap<String, Metadata>()
    private var installedKeys: Set<String>? = null
    private val dirtyKeys = HashSet<String>()
    private val dirtyPackages = HashSet<String>()
    private var inventoryDirty = true
    private var clearMetadata = false
    private var configuration: Configuration? = null
    private val _configRevision = MutableStateFlow(0L)
    val configRevision = _configRevision.asStateFlow()

    fun notifyConfigChanged() {
        synchronized(lock) { _configRevision.value++ }
    }

    fun invalidatePackage(packageName: String, userId: Int, action: String? = null) {
        synchronized(lock) {
            inventoryDirty = true
            if (userId < 0 || action == Intent.ACTION_PACKAGE_REPLACED || action == Intent.ACTION_PACKAGE_ADDED) {
                // An APK update can change resources for every user with this package.
                dirtyPackages.add(packageName)
            } else {
                dirtyKeys.add("$packageName#$userId")
            }
        }
    }

    fun invalidateAll() {
        synchronized(lock) {
            inventoryDirty = true
            clearMetadata = true
        }
    }

    fun invalidateInventory() {
        synchronized(lock) { inventoryDirty = true }
    }

    fun load(
        force: Boolean = false,
        validateInventory: Boolean = false,
        preferSystem: Boolean = false,
        onProgress: ((List<AppItem>) -> Unit)? = null,
    ): List<AppItem> {
        val started = SystemClock.elapsedRealtime()
        val context = AppContext.context
        val pm = context.packageManager
        val newConfiguration = Configuration(context.resources.configuration)
        val dirty: Set<String>
        val packages: Set<String>
        val enumerate: Boolean
        synchronized(lock) {
            if (configuration != newConfiguration) {
                configuration = newConfiguration
                clearMetadata = true
            }
            if (force || clearMetadata) {
                metadata.clear()
                icons.evictAll()
            }
            clearMetadata = false
            dirty = dirtyKeys.toSet()
            packages = dirtyPackages.toSet()
            dirtyKeys.clear()
            dirtyPackages.clear()
            enumerate = force || validateInventory || inventoryDirty || installedKeys == null
            inventoryDirty = false
        }
        metadata.keys.removeAll { it in dirty || it.substringBeforeLast('#') in packages }
        val keys = try {
            if (enumerate) RootPackageRepository.loadManagedAppKeySet().also { installedKeys = it }
            else installedKeys.orEmpty()
        } catch (e: Exception) {
            synchronized(lock) { inventoryDirty = true }
            throw e
        }
        metadata.keys.retainAll(keys)
        val inventoryMs = SystemClock.elapsedRealtime() - started

        val myUserId = Process.myUserHandle().hashCode()
        val cachedByKey = HashMap<String, Metadata?>(keys.size)
        var hasUncachedMyUser = false
        val parsed = ArrayList<Triple<String, String, Int>>(keys.size)
        for (key in keys) {
            val packageName = key.substringBeforeLast('#')
            val userId = key.substringAfterLast('#').toInt()
            val cached = metadata[key]?.takeIf {
                !enumerate || (it.apkModified > 0L && it.info?.sourceDir?.let { path ->
                    File(path).lastModified() == it.apkModified
                } == true)
            }
            cachedByKey[key] = cached
            if (cached == null && userId == myUserId) {
                hasUncachedMyUser = true
            }
            parsed.add(Triple(key, packageName, userId))
        }

        val preloadedMyUserInfo: Map<String, ApplicationInfo> = if (hasUncachedMyUser) {
            try {
                pm.getInstalledApplications(0).associateBy { it.packageName }
            } catch (_: RuntimeException) {
                emptyMap()
            }
        } else {
            emptyMap()
        }

        val ordered = if (onProgress != null) {
            orderMetadataLoadCandidates(
                candidates = parsed.map { (key, packageName, userId) ->
                    val cached = cachedByKey[key]
                    val likelySystem = cached?.system
                        ?: if (userId == myUserId) preloadedMyUserInfo[packageName]?.let(PKGUtils::isSystemApp) else null
                    MetadataLoadCandidate(
                        key = key,
                        packageName = packageName,
                        userId = userId,
                        likelySystem = likelySystem,
                        configPriority = configPriority(packageName, userId),
                    )
                },
                preferSystem = preferSystem,
            )
        } else {
            parsed.map { (key, packageName, userId) ->
                MetadataLoadCandidate(key, packageName, userId, null, 0)
            }
        }

        var misses = 0
        var missesSinceEmit = 0
        var enteredNonPreferred = false
        val apps = ArrayList<AppItem>(ordered.size)
        val pendingBattery = ArrayList<AppItem>()

        for (candidate in ordered) {
            val isNonPreferred = candidate.likelySystem != null && candidate.likelySystem != preferSystem
            if (onProgress != null && !enteredNonPreferred && isNonPreferred) {
                enteredNonPreferred = true
                if (apps.isNotEmpty() && (missesSinceEmit > 0 || pendingBattery.isNotEmpty())) {
                    applyBatteryOptimizationStates(pendingBattery)
                    pendingBattery.clear()
                    onProgress(sortApps(apps))
                    missesSinceEmit = 0
                }
            }

            val cached = cachedByKey[candidate.key]
            val preloaded = if (candidate.userId == myUserId) preloadedMyUserInfo[candidate.packageName] else null
            val info = cached ?: loadMetadata(pm, candidate.packageName, candidate.userId, preloaded).also {
                metadata.remove(candidate.key)
                if (it.info != null) metadata[candidate.key] = it
                misses++
                missesSinceEmit++
            }
            val item = AppItem().apply {
                packageName = candidate.packageName
                userId = candidate.userId
                appName = info.name
                applicationInfo = info.info
                systemApp = info.system
                white = AppConfigs.isWhiteApp(candidate.packageName, candidate.userId)
                black = AppConfigs.isBlackApp(candidate.packageName, candidate.userId)
                backgroundPlay = AppConfigs.isBackgroundPlayAllowed(candidate.packageName, candidate.userId)
                locationCheck = if (AppConfigs.isLocationUseAllowed(candidate.packageName, candidate.userId)) 1 else 0
                networkCheck = AppConfigs.isNetworkMessageAllowed(candidate.packageName, candidate.userId)
                networkSpeedEnabled = AppConfigs.isNetworkSpeedAllowed(candidate.packageName, candidate.userId)
                blockAutostart = AppConfigs.isAutostartBlocked(candidate.packageName, candidate.userId)
                backgroundOomAdj = AppConfigs.getBackgroundOomAdj(candidate.packageName, candidate.userId)
                processConfig = AppConfigs.getExcludedProcesses(candidate.packageName, candidate.userId).isNotEmpty()
                    || AppConfigs.getKilledProcesses(candidate.packageName, candidate.userId).isNotEmpty()
            }
            apps.add(item)
            if (!item.systemApp) {
                pendingBattery.add(item)
            }

            if (onProgress != null && missesSinceEmit >= METADATA_PROGRESS_BATCH_SIZE) {
                applyBatteryOptimizationStates(pendingBattery)
                pendingBattery.clear()
                onProgress(sortApps(apps))
                missesSinceEmit = 0
            }
        }
        val metadataMs = SystemClock.elapsedRealtime() - started - inventoryMs
        applyBatteryOptimizationStates(pendingBattery)
        val sorted = sortApps(apps)
        Log.d("CirnoAppList", "apps=${apps.size} enumerate=$enumerate metadataMisses=$misses " +
            "inventoryMs=$inventoryMs metadataMs=$metadataMs totalMs=${SystemClock.elapsedRealtime() - started}")
        return sorted
    }

    private fun applyBatteryOptimizationStates(userApps: List<AppItem>) {
        if (userApps.isEmpty()) return
        if (GlobalSettings.BATTERY_OPT_MODE_APP != GlobalVars.globalSettings?.batteryOptimizationMode) return
        val states = BatteryOptimizationBinder.getInstance()?.getBatteryOptimizationStates(
            userApps.map { it.packageName },
            userApps.map { it.userId }.toIntArray(),
        )
        userApps.forEachIndexed { index, app ->
            app.idle = states?.getOrNull(index) == BatteryOptimizationBinderFacade.BATTERY_OPTIMIZATION_DISABLED
        }
    }

    private fun sortApps(apps: List<AppItem>): List<AppItem> =
        apps.sortedWith(compareBy<AppItem> { priority(it) }
            .thenBy { it.appName.lowercase(Locale.ROOT) })

    private fun configPriority(packageName: String, userId: Int): Int = when {
        AppConfigs.isWhiteApp(packageName, userId) -> 0
        AppConfigs.isBackgroundPlayAllowed(packageName, userId)
            || AppConfigs.isLocationUseAllowed(packageName, userId)
            || AppConfigs.isNetworkMessageAllowed(packageName, userId)
            || AppConfigs.isNetworkSpeedAllowed(packageName, userId)
            || AppConfigs.isAutostartBlocked(packageName, userId)
            || AppConfigs.isValidBackgroundOomAdj(AppConfigs.getBackgroundOomAdj(packageName, userId))
            || AppConfigs.getExcludedProcesses(packageName, userId).isNotEmpty()
            || AppConfigs.getKilledProcesses(packageName, userId).isNotEmpty() -> 1
        AppConfigs.isBlackApp(packageName, userId) -> 2
        else -> 3
    }

    private fun loadMetadata(
        pm: PackageManager,
        packageName: String,
        userId: Int,
        preloadedInfo: ApplicationInfo? = null,
    ): Metadata {
        val info = preloadedInfo ?: PackageEventMonitor.loadApplicationInfo(pm, packageName, userId)
        val suffix = if (userId == 0) "" else "#$userId"
        val name = try { info?.loadLabel(pm)?.toString() ?: packageName } catch (_: RuntimeException) { packageName }
        return Metadata(name + suffix, info, info?.let(PKGUtils::isSystemApp) ?: false,
            info?.sourceDir?.let { File(it).lastModified() } ?: 0L)
    }

    fun cachedIcon(app: AppItem): Drawable? = app.applicationInfo?.let {
        icons.get(IconKey(app.packageName, app.userId, it))
    }

    fun loadIcon(app: AppItem): Drawable? {
        val info = app.applicationInfo ?: return null
        val key = IconKey(app.packageName, app.userId, info)
        icons.get(key)?.let { return it }
        return try {
            info.loadIcon(AppContext.context.packageManager)?.also { icons.put(key, it) }
        } catch (e: RuntimeException) {
            Log.w("CirnoAppList", "Icon unavailable: ${app.packageName}#${app.userId}", e)
            null
        }
    }

    private fun priority(app: AppItem): Int = when {
        app.white -> 0
        app.backgroundPlay || app.locationCheck != 0 || app.networkCheck || app.networkSpeedEnabled
            || app.processConfig || app.blockAutostart || app.idle
            || AppConfigs.isValidBackgroundOomAdj(app.backgroundOomAdj) -> 1
        app.black -> 2
        else -> 3
    }
}
