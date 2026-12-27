package io.github.adkimsm.cirno.ui.core.feature

import android.content.Context
import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import io.github.adkimsm.cirno.CommonConstants
import io.github.adkimsm.cirno.GlobalVars
import io.github.adkimsm.cirno.R
import io.github.adkimsm.cirno.binder.BinderService
import io.github.adkimsm.cirno.configs.checkers.AppConfigs
import io.github.adkimsm.cirno.configs.settings.GlobalSettings
import io.github.adkimsm.cirno.provide.ApplicationBinder
import io.github.adkimsm.cirno.provide.BatteryOptimizationBinder
import io.github.adkimsm.cirno.provide.BatteryOptimizationBinderFacade
import io.github.adkimsm.cirno.ui.core.dialog.BackgroundOomAdjCustomDialog
import io.github.adkimsm.cirno.ui.core.utils.AppContext
import io.github.adkimsm.cirno.ui.core.utils.AppListRepository
import io.github.adkimsm.cirno.ui.core.utils.HookStatusRepository
import io.github.adkimsm.cirno.ui.core.utils.PackageEventMonitor
import io.github.adkimsm.cirno.ui.core.utils.RootConfigSaveScope
import io.github.adkimsm.cirno.utils.PKGUtils
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

private val batteryOptimizationChangeIds = ConcurrentHashMap<String, AtomicLong>()
private val presetAdjs = intArrayOf(0, 100, 200, 500, 800, 900, 999)

private fun batteryOptimizationKey(packageName: String, userId: Int): String = "$packageName#$userId"

private fun nextBatteryOptimizationChangeId(key: String): Long =
    batteryOptimizationChangeIds.computeIfAbsent(key) { AtomicLong(0L) }.incrementAndGet()

private fun currentBatteryOptimizationChangeId(key: String): Long =
    batteryOptimizationChangeIds[key]?.get() ?: 0L

@Immutable
data class AppConfigTarget(
    val appName: String,
    val packageName: String,
    val userId: Int,
    val initialSystemApp: Boolean?,
) {
    companion object {
        fun fromIntent(intent: Intent?): AppConfigTarget? {
            if (intent == null) return null
            val packageName = intent.getStringExtra("packageName") ?: return null
            val appName = intent.getStringExtra("appName") ?: "App"
            val userId = intent.getStringExtra("userId")?.toIntOrNull() ?: 0
            val systemApp = intent.takeIf { it.hasExtra("isSystemApp") }?.getBooleanExtra("isSystemApp", false)
            return AppConfigTarget(
                appName = appName,
                packageName = packageName,
                userId = userId,
                initialSystemApp = systemApp,
            )
        }
    }
}

fun backgroundOomAdjSelectedIndex(adj: Int): Int {
    if (adj == AppConfigs.BACKGROUND_OOM_ADJ_DEFAULT) {
        return 0
    }
    val presetIndex = presetAdjs.indexOf(adj)
    return if (presetIndex >= 0) presetIndex + 1 else presetAdjs.size + 1
}

fun backgroundOomAdjForPresetIndex(index: Int): Int? = when (index) {
    0 -> AppConfigs.BACKGROUND_OOM_ADJ_DEFAULT
    in 1..presetAdjs.size -> presetAdjs[index - 1]
    else -> null
}

@Composable
fun backgroundOomAdjItems(currentAdj: Int): List<String> {
    val customText = if (AppConfigs.isValidBackgroundOomAdj(currentAdj) && currentAdj !in presetAdjs) {
        stringResource(R.string.background_oom_level_custom_value, currentAdj)
    } else {
        stringResource(R.string.background_oom_level_custom)
    }
    return listOf(
        stringResource(R.string.background_oom_level_default),
        stringResource(R.string.background_oom_level_keep_alive),
        stringResource(R.string.background_oom_level_visible),
        stringResource(R.string.background_oom_level_perceptible),
        stringResource(R.string.background_oom_level_service),
        stringResource(R.string.background_oom_level_service_b),
        stringResource(R.string.background_oom_level_cached),
        stringResource(R.string.background_oom_level_low),
        customText,
    )
}

class AppConfigStateHolder(
    val packageName: String,
    val userId: Int,
    initialSystemApp: Boolean?,
    val isBuiltinWhitelistApp: Boolean,
    private val showToast: (String) -> Unit = AppContext::showToast,
) {
    var isSystemApp by mutableStateOf(initialSystemApp)
        private set
    var packetAvailable by mutableStateOf<Boolean?>(null)
    val processList = mutableStateListOf<String>()
    val processExclusions = mutableStateListOf<String>()
    var processListLoaded by mutableStateOf(false)

    var black by mutableStateOf(AppConfigs.isBlackApp(packageName, userId))
    var white by mutableStateOf(AppConfigs.isWhiteApp(packageName, userId))
    var userWhitelist by mutableStateOf(AppConfigs.hasUserWhitelist(packageName, userId))
    var batteryOptimizationEnabled by mutableStateOf(AppConfigs.isBatteryOptimizationEnabled(packageName, userId))
        private set
    private var effectiveBatteryOptimization by mutableStateOf<Boolean?>(null)
    val batteryOptimizationUnknown: Boolean
        get() = effectiveBatteryOptimization == null
    val batteryOptimizationDiffers: Boolean
        get() = effectiveBatteryOptimization?.let { it != batteryOptimizationEnabled } == true
    var batteryOptimizationUpdating by mutableStateOf(false)
    val batteryOptimizationTakeoverEnabled: Boolean
        get() = GlobalSettings.BATTERY_OPT_MODE_APP == GlobalVars.globalSettings?.batteryOptimizationMode
    var backgroundPlay by mutableStateOf(AppConfigs.isBackgroundPlayAllowed(packageName, userId))
    var locationUse by mutableStateOf(AppConfigs.isLocationUseAllowed(packageName, userId))
    var networkMessage by mutableStateOf(AppConfigs.isNetworkMessageAllowed(packageName, userId))
    var networkSpeed by mutableStateOf(AppConfigs.isNetworkSpeedAllowed(packageName, userId))
    var ongoingNotification by mutableStateOf(AppConfigs.isOngoingNotificationAllowed(packageName, userId))
        private set
    var whitelistOrOngoingNotificationUpdating by mutableStateOf(false)
        private set
    var blockAutostart by mutableStateOf(AppConfigs.isAutostartBlocked(packageName, userId))
    var backgroundOomAdj by mutableStateOf(AppConfigs.getBackgroundOomAdj(packageName, userId))
    var showBackgroundOomAdjCustomDialog by mutableStateOf(false)

    val showExemptions: Boolean
        get() = (!isBuiltinWhitelistApp && isSystemApp == false) || black

    val showProcessControl: Boolean
        get() = processListLoaded && !userWhitelist &&
            (isBuiltinWhitelistApp || isSystemApp != null) &&
            (isSystemApp == true || isBuiltinWhitelistApp) == black

    suspend fun loadSystemApp(context: Context) {
        if (isSystemApp != null) return
        isSystemApp = withContext(Dispatchers.IO) {
            PackageEventMonitor.loadApplicationInfo(context.packageManager, packageName, userId)
                ?.let(PKGUtils::isSystemApp)
        }
    }

    suspend fun loadProcessList() {
        val (names, excluded) = withContext(Dispatchers.IO) {
            val processNames = mutableListOf<String>()
            BinderService.waitForConnection(1500L)
            val appBinder = ApplicationBinder.getInstance()
            if (appBinder != null) {
                try {
                    processNames.addAll(appBinder.getProcessesForApp(packageName, userId))
                } catch (_: Throwable) {
                }
            }
            processNames to AppConfigs.getExcludedProcesses(packageName, userId)
        }
        processList.clear()
        processList.addAll(names.filter { it.isNotBlank() }.distinct().sorted())
        processExclusions.clear()
        processExclusions.addAll(excluded)
        processListLoaded = true
    }

    suspend fun loadBatteryOptimization() {
        if (!batteryOptimizationTakeoverEnabled) return
        effectiveBatteryOptimization = withContext(Dispatchers.IO) { readEffectiveBatteryOptimization() }
    }

    private fun readEffectiveBatteryOptimization(): Boolean? {
        return when (BatteryOptimizationBinder.getInstance()?.getBatteryOptimizationState(packageName, userId)) {
            BatteryOptimizationBinderFacade.BATTERY_OPTIMIZATION_ENABLED -> true
            BatteryOptimizationBinderFacade.BATTERY_OPTIMIZATION_DISABLED -> false
            else -> null
        }
    }

    suspend fun loadPacketAvailable() {
        packetAvailable = withContext(Dispatchers.IO) {
            HookStatusRepository.isPacketAvailable()
        }
    }

    fun enforcePacketAvailability() {
        if (packetAvailable == false && networkMessage) {
            networkMessage = false
            AppConfigs.setNetworkMessageAllowed(packageName, userId, false)
            saveApplicationSettingsAsync()
        }
    }

    fun saveApplicationSettingsAsync(defaultError: String = "配置更新失败", onFailed: (String) -> Unit = {}) {
        RootConfigSaveScope.saveApplicationSettingsAsync(
            defaultError = defaultError,
            onFailed = onFailed,
        )
    }

    fun onWhiteChanged(checked: Boolean) {
        if (isBuiltinWhitelistApp || whitelistOrOngoingNotificationUpdating) return
        val prevWhite = white
        val prevUserWhite = userWhitelist
        val prevBackground = backgroundPlay
        val prevLocation = locationUse
        val prevNetwork = networkMessage
        val prevNetworkSpeed = networkSpeed
        val prevOngoingNotification = ongoingNotification

        whitelistOrOngoingNotificationUpdating = true
        white = checked
        userWhitelist = checked
        AppConfigs.setWhiteApp(packageName, userId, checked)
        if (checked) {
            backgroundPlay = false
            AppConfigs.setBackgroundPlayAllowed(packageName, userId, false)
            locationUse = false
            AppConfigs.setLocationUseAllowed(packageName, userId, false)
            networkMessage = false
            AppConfigs.setNetworkMessageAllowed(packageName, userId, false)
            networkSpeed = false
            AppConfigs.setNetworkSpeedAllowed(packageName, userId, false)
            ongoingNotification = false
        }

        RootConfigSaveScope.saveApplicationSettingsAndThen(
            "白名单更新失败",
            onSuccess = { whitelistOrOngoingNotificationUpdating = false },
            onFailed = { error ->
                white = prevWhite
                userWhitelist = prevUserWhite
                AppConfigs.setWhiteApp(packageName, userId, prevWhite)
                backgroundPlay = prevBackground
                AppConfigs.setBackgroundPlayAllowed(packageName, userId, prevBackground)
                locationUse = prevLocation
                AppConfigs.setLocationUseAllowed(packageName, userId, prevLocation)
                networkMessage = prevNetwork
                AppConfigs.setNetworkMessageAllowed(packageName, userId, prevNetwork)
                networkSpeed = prevNetworkSpeed
                AppConfigs.setNetworkSpeedAllowed(packageName, userId, prevNetworkSpeed)
                ongoingNotification = prevOngoingNotification
                AppConfigs.setOngoingNotificationAllowed(packageName, userId, prevOngoingNotification)
                whitelistOrOngoingNotificationUpdating = false
                showToast(error)
            },
        )
    }

    fun onBlackChanged(checked: Boolean) {
        val prevBlack = black
        black = checked
        AppConfigs.setBlackApp(packageName, userId, checked)

        saveApplicationSettingsAsync("黑名单更新失败") { error ->
            black = prevBlack
            AppConfigs.setBlackApp(packageName, userId, prevBlack)
            showToast(error)
        }
    }

    fun onBatteryOptimizationChanged(enabled: Boolean, errorText: String) {
        if (isSystemApp != false || !batteryOptimizationTakeoverEnabled ||
            batteryOptimizationUnknown || batteryOptimizationUpdating
        ) return
        val key = batteryOptimizationKey(packageName, userId)
        val changeId = nextBatteryOptimizationChangeId(key)
        val previous = AppConfigs.getBatteryOptimizationPreference(packageName, userId)
        batteryOptimizationUpdating = true
        batteryOptimizationEnabled = enabled
        AppConfigs.setBatteryOptimizationEnabled(packageName, userId, enabled)
        RootConfigSaveScope.saveApplicationSettingsAndThen(
            errorText,
            onSuccess = {
                if (changeId != currentBatteryOptimizationChangeId(key)) {
                    batteryOptimizationUpdating = false
                    return@saveApplicationSettingsAndThen
                }
                if (!batteryOptimizationTakeoverEnabled) {
                    batteryOptimizationUpdating = false
                    return@saveApplicationSettingsAndThen
                }
                CoroutineScope(Dispatchers.IO).launch {
                    val success = if (!batteryOptimizationTakeoverEnabled) {
                        true
                    } else {
                        BatteryOptimizationBinder.getInstance()
                            ?.setBatteryOptimizationEnabled(packageName, userId, enabled) == true
                    }
                    val effective = readEffectiveBatteryOptimization()
                    withContext(Dispatchers.Main) {
                        batteryOptimizationUpdating = false
                        if (changeId != currentBatteryOptimizationChangeId(key)) return@withContext
                        if (!batteryOptimizationTakeoverEnabled) return@withContext
                        effectiveBatteryOptimization = effective
                        if (!success) {
                            batteryOptimizationEnabled = previous ?: true
                            AppConfigs.setBatteryOptimizationEnabled(packageName, userId, previous)
                            RootConfigSaveScope.saveApplicationSettingsAsync(errorText)
                            showToast(errorText)
                        }
                        AppListRepository.notifyConfigChanged()
                    }
                }
            },
            onFailed = { error ->
                batteryOptimizationUpdating = false
                if (changeId != currentBatteryOptimizationChangeId(key)) return@saveApplicationSettingsAndThen
                batteryOptimizationEnabled = previous ?: true
                AppConfigs.setBatteryOptimizationEnabled(packageName, userId, previous)
                showToast(error)
            },
        )
    }

    fun onBackgroundPlayChanged(checked: Boolean, whitelistBlockedText: String) {
        if (userWhitelist && checked) {
            showToast(whitelistBlockedText)
            return
        }
        val previous = backgroundPlay
        backgroundPlay = checked
        AppConfigs.setBackgroundPlayAllowed(packageName, userId, checked)
        saveApplicationSettingsAsync("后台播放配置更新失败") { error ->
            backgroundPlay = previous
            AppConfigs.setBackgroundPlayAllowed(packageName, userId, previous)
            showToast(error)
        }
    }

    fun onLocationUseChanged(checked: Boolean, whitelistBlockedText: String) {
        if (userWhitelist && checked) {
            showToast(whitelistBlockedText)
            return
        }
        val previous = locationUse
        locationUse = checked
        AppConfigs.setLocationUseAllowed(packageName, userId, checked)
        saveApplicationSettingsAsync("定位配置更新失败") { error ->
            locationUse = previous
            AppConfigs.setLocationUseAllowed(packageName, userId, previous)
            showToast(error)
        }
    }

    fun onNetworkMessageChanged(checked: Boolean, whitelistBlockedText: String) {
        if (userWhitelist && checked) {
            showToast(whitelistBlockedText)
            return
        }
        val previous = networkMessage
        networkMessage = checked
        AppConfigs.setNetworkMessageAllowed(packageName, userId, checked)
        saveApplicationSettingsAsync("网络消息配置更新失败") { error ->
            networkMessage = previous
            AppConfigs.setNetworkMessageAllowed(packageName, userId, previous)
            showToast(error)
        }
    }

    fun onNetworkSpeedChanged(checked: Boolean, whitelistBlockedText: String) {
        if (userWhitelist && checked) {
            showToast(whitelistBlockedText)
            return
        }
        val previous = networkSpeed
        networkSpeed = checked
        AppConfigs.setNetworkSpeedAllowed(packageName, userId, checked)
        saveApplicationSettingsAsync("网速识别配置更新失败") { error ->
            networkSpeed = previous
            AppConfigs.setNetworkSpeedAllowed(packageName, userId, previous)
            showToast(error)
        }
    }

    fun onOngoingNotificationChanged(checked: Boolean, errorText: String) {
        if (userWhitelist || whitelistOrOngoingNotificationUpdating) return
        val previous = ongoingNotification
        whitelistOrOngoingNotificationUpdating = true
        ongoingNotification = checked
        AppConfigs.setOngoingNotificationAllowed(packageName, userId, checked)
        RootConfigSaveScope.saveApplicationSettingsAndThen(
            errorText,
            onSuccess = { whitelistOrOngoingNotificationUpdating = false },
            onFailed = { error ->
                ongoingNotification = previous
                AppConfigs.setOngoingNotificationAllowed(packageName, userId, previous)
                whitelistOrOngoingNotificationUpdating = false
                showToast(error)
            },
        )
    }

    fun onBlockAutostartChanged(checked: Boolean, whitelistBlockedText: String) {
        if (userWhitelist && checked) {
            showToast(whitelistBlockedText)
            return
        }
        val previous = blockAutostart
        blockAutostart = checked
        AppConfigs.setAutostartBlocked(packageName, userId, checked)
        saveApplicationSettingsAsync("自启动拦截配置更新失败") { error ->
            blockAutostart = previous
            AppConfigs.setAutostartBlocked(packageName, userId, previous)
            showToast(error)
        }
    }

    fun onBackgroundOomAdjPresetSelected(index: Int, errorText: String) {
        val adj = backgroundOomAdjForPresetIndex(index)
        if (adj == null) {
            showBackgroundOomAdjCustomDialog = true
            return
        }
        commitBackgroundOomAdj(adj, errorText)
    }

    fun commitBackgroundOomAdj(adj: Int, errorText: String) {
        val previous = backgroundOomAdj
        showBackgroundOomAdjCustomDialog = false
        backgroundOomAdj = adj
        AppConfigs.setBackgroundOomAdj(packageName, userId, adj)
        saveApplicationSettingsAsync(errorText) { error ->
            backgroundOomAdj = previous
            AppConfigs.setBackgroundOomAdj(packageName, userId, previous)
            showToast(error)
        }
    }

    fun dismissBackgroundOomAdjDialog() {
        showBackgroundOomAdjCustomDialog = false
    }

    fun setProcessBehavior(processName: String, selected: Int, behaviorState: MutableState<Int>) {
        val previous = behaviorState.value
        behaviorState.value = selected
        AppConfigs.setProcessBehavior(packageName, userId, processName, selected)
        saveApplicationSettingsAsync("进程配置更新失败") { error ->
            behaviorState.value = previous
            AppConfigs.setProcessBehavior(packageName, userId, processName, previous)
            showToast(error)
        }
    }
}

@Composable
fun rememberAppConfigState(
    target: AppConfigTarget,
    showToast: (String) -> Unit = AppContext::showToast,
): AppConfigStateHolder {
    val context = LocalContext.current
    val packageRevision by PackageEventMonitor.revision.collectAsState()
    val holder = remember(target.packageName, target.userId, target.initialSystemApp) {
        AppConfigStateHolder(
            packageName = target.packageName,
            userId = target.userId,
            initialSystemApp = target.initialSystemApp,
            isBuiltinWhitelistApp = CommonConstants.isWhitelistApps(target.packageName),
            showToast = showToast,
        )
    }
    LaunchedEffect(holder, packageRevision) { holder.loadSystemApp(context) }
    LaunchedEffect(target.packageName, target.userId) { holder.loadProcessList() }
    LaunchedEffect(target.packageName, target.userId) { holder.loadBatteryOptimization() }
    LaunchedEffect(Unit) { holder.loadPacketAvailable() }
    LaunchedEffect(holder.packetAvailable, holder.networkMessage) { holder.enforcePacketAvailability() }
    return holder
}

@Composable
fun AppConfigOomAdjDialogHost(holder: AppConfigStateHolder) {
    if (holder.showBackgroundOomAdjCustomDialog) {
        val errorText = stringResource(R.string.background_oom_level_update_failed)
        BackgroundOomAdjCustomDialog(
            initialAdj = holder.backgroundOomAdj,
            onDismissRequest = { holder.dismissBackgroundOomAdjDialog() },
            onConfirm = { holder.commitBackgroundOomAdj(it, errorText) },
        )
    }
}
