package io.github.adkimsm.cirno.ui.core.feature

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import io.github.adkimsm.cirno.GlobalVars
import io.github.adkimsm.cirno.R
import io.github.adkimsm.cirno.configs.settings.GlobalSettings
import io.github.adkimsm.cirno.log.Diagnostics
import io.github.adkimsm.cirno.provide.BatteryOptimizationBinder
import io.github.adkimsm.cirno.ui.core.style.AppColorSpec
import io.github.adkimsm.cirno.ui.core.style.AppPaletteStyle
import io.github.adkimsm.cirno.ui.core.style.AppState
import io.github.adkimsm.cirno.ui.core.style.KeyColors
import io.github.adkimsm.cirno.ui.core.style.UiStyle
import io.github.adkimsm.cirno.ui.core.style.themeColorSpecLabel
import io.github.adkimsm.cirno.ui.core.style.themePaletteStyleLabel
import io.github.adkimsm.cirno.ui.core.utils.AppContext
import io.github.adkimsm.cirno.ui.core.utils.AppListRepository
import io.github.adkimsm.cirno.ui.core.utils.ConfigBackupZipUtils
import io.github.adkimsm.cirno.ui.core.utils.HookStatusRepository
import io.github.adkimsm.cirno.ui.core.utils.RootConfigRepository
import io.github.adkimsm.cirno.ui.core.utils.RootConfigSaveScope
import io.github.adkimsm.cirno.ui.core.utils.RootFreezerRepository
import io.github.adkimsm.cirno.ui.core.utils.UiPrefs
import io.github.adkimsm.cirno.ui.core.utils.UpdateChecker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

private const val REKERNEL_KERNEL_LABEL = "Re-Kernel Kernel (C / Rust Binder)"
private const val REKERNEL_EBPF_LABEL = "Re-Kernel eBPF (C / Rust Binder)"

fun hookTypeValue(label: String): String = when (label) {
    "Auto" -> GlobalSettings.HOOK_TYPE_AUTO
    "Millet" -> GlobalSettings.HOOK_TYPE_MILLET
    "Hans" -> GlobalSettings.HOOK_TYPE_HANS
    "Vivo" -> GlobalSettings.HOOK_TYPE_VIVO
    "Re-Kernel Kernel", REKERNEL_KERNEL_LABEL -> GlobalSettings.HOOK_TYPE_REKERNEL
    "ReKernel-X" -> GlobalSettings.HOOK_TYPE_REKERNEL_X
    "Re-Kernel eBPF", REKERNEL_EBPF_LABEL -> GlobalSettings.HOOK_TYPE_REKERNEL_EBPF
    "nkBinder" -> GlobalSettings.HOOK_TYPE_NKBINDER
    else -> label.lowercase()
}

fun hookTypeLabel(value: String): String = when (value) {
    GlobalSettings.HOOK_TYPE_AUTO -> "Auto"
    GlobalSettings.HOOK_TYPE_MILLET -> "Millet"
    GlobalSettings.HOOK_TYPE_HANS -> "Hans"
    GlobalSettings.HOOK_TYPE_VIVO -> "Vivo"
    GlobalSettings.HOOK_TYPE_REKERNEL, "Re-Kernel Kernel" -> REKERNEL_KERNEL_LABEL
    GlobalSettings.HOOK_TYPE_REKERNEL_X -> "ReKernel-X"
    GlobalSettings.HOOK_TYPE_REKERNEL_EBPF, "Re-Kernel eBPF" -> REKERNEL_EBPF_LABEL
    GlobalSettings.HOOK_TYPE_NKBINDER -> "nkBinder"
    else -> value
}

const val NETWORK_SPEED_THRESHOLD_MIN = 1024
const val NETWORK_SPEED_THRESHOLD_MAX = 2097152
private const val NETWORK_SPEED_THRESHOLD_STEP = 1024

fun snapSpeedThreshold(value: Float): Float {
    val snapped = (value / NETWORK_SPEED_THRESHOLD_STEP).roundToInt() * NETWORK_SPEED_THRESHOLD_STEP
    return snapped.coerceIn(NETWORK_SPEED_THRESHOLD_MIN, NETWORK_SPEED_THRESHOLD_MAX).toFloat()
}

fun formatSpeedThreshold(bytesPerSec: Int): String {
    if (bytesPerSec < 1048576) return "${bytesPerSec / 1024} KB/s"
    return String.format("%.2f MB/s", bytesPerSec / 1048576.0)
}

fun batteryOptModeToIndex(mode: String): Int = when (mode) {
    GlobalSettings.BATTERY_OPT_MODE_DISABLED -> 1
    else -> 0
}

fun indexToBatteryOptMode(index: Int): String = when (index) {
    1 -> GlobalSettings.BATTERY_OPT_MODE_DISABLED
    else -> GlobalSettings.BATTERY_OPT_MODE_APP
}

fun logLevelToIndex(level: String): Int = when (level) {
    GlobalSettings.LOG_LEVEL_NONE -> 0
    GlobalSettings.LOG_LEVEL_DEBUG -> 2
    else -> 1
}

fun indexToLogLevel(index: Int): String = when (index) {
    0 -> GlobalSettings.LOG_LEVEL_NONE
    2 -> GlobalSettings.LOG_LEVEL_DEBUG
    else -> GlobalSettings.LOG_LEVEL_INFO
}

class SettingsStateHolder(
    context: Context,
    var globalSettings: GlobalSettings,
    private val showToast: (String) -> Unit = AppContext::showToast,
) {
    var hookStatus by mutableStateOf<HookStatusRepository.HookStatusSnapshot?>(null)

    var freezeDelay by mutableFloatStateOf(globalSettings.freezeDelay.toFloat())
    var wakeFreezeDelay by mutableFloatStateOf(globalSettings.wakeFreezeDelay.toFloat())
    var networkSpeedThreshold by mutableFloatStateOf(globalSettings.networkSpeedThreshold.toFloat())
    var freezerModeIndex by mutableIntStateOf(if (globalSettings.freezerMode == GlobalSettings.FREEZER_MODE_FROZEN) 1 else 0)
    var batteryOptimizationModeIndex by mutableIntStateOf(batteryOptModeToIndex(globalSettings.batteryOptimizationMode))
    private var batteryOptimizationModeChangeId = 0L

    var uiStyleIndex by mutableIntStateOf(UiStyle.entries.indexOf(UiPrefs.getUiStyle(context)).coerceAtLeast(0))
    var navIndex by mutableIntStateOf(UiPrefs.getNavigationStyle(context).coerceIn(0, 2))
    var themeIndex by mutableIntStateOf(UiPrefs.getColorMode(context).coerceIn(0, 5))
    var keyColorIndex by mutableIntStateOf(UiPrefs.getThemeKeyColor(context).coerceIn(0, KeyColors.size))
    var colorSpecIndex by mutableIntStateOf(UiPrefs.getThemeColorSpec(context).coerceIn(0, AppColorSpec.entries.lastIndex))
    var paletteStyleIndex by mutableIntStateOf(UiPrefs.getThemePaletteStyle(context).coerceIn(0, AppPaletteStyle.entries.lastIndex))
    var blurEnabled by mutableIntStateOf(if (UiPrefs.getBlur(context)) 1 else 0)

    var updateChannelIndex by mutableIntStateOf(if (UpdateChecker.getUpdateChannel(context) == UpdateChecker.CHANNEL_CI) 1 else 0)
    var showCiChannelConfirm by mutableStateOf(false)
    var showClearConfigConfirm by mutableStateOf(false)
    var clearingConfig by mutableStateOf(false)
        private set
    var configVersion by mutableIntStateOf(0)
        private set
    var levelIndex by mutableIntStateOf(logLevelToIndex(globalSettings.logLevel))

    suspend fun loadHookStatus() {
        hookStatus = withContext(Dispatchers.IO) {
            HookStatusRepository.loadHookStatusSnapshot()
        }
    }

    fun onUiStyleSelected(
        context: Context,
        index: Int,
        updateAppState: ((AppState) -> AppState) -> Unit,
    ) {
        val style = UiStyle.entries.getOrNull(index) ?: return
        uiStyleIndex = index
        UiPrefs.setUiStyle(context, style)
        updateAppState { state -> state.copy(uiStyle = style) }
    }

    fun saveGlobalSettingsAsync(defaultError: String, onFailed: () -> Unit = {}) {
        RootConfigSaveScope.saveGlobalSettingsAsync(
            defaultError = defaultError,
            onFailed = onFailed,
        )
    }

    fun reloadAfterRestore(context: Context) {
        ++batteryOptimizationModeChangeId
        globalSettings = GlobalVars.globalSettings ?: globalSettings
        syncLocalStateFromSettings(context)
        configVersion++
    }

    fun syncLocalStateFromSettings(context: Context) {
        freezeDelay = globalSettings.freezeDelay.toFloat()
        wakeFreezeDelay = globalSettings.wakeFreezeDelay.toFloat()
        networkSpeedThreshold = globalSettings.networkSpeedThreshold.toFloat()
        freezerModeIndex = if (globalSettings.freezerMode == GlobalSettings.FREEZER_MODE_FROZEN) 1 else 0
        batteryOptimizationModeIndex = batteryOptModeToIndex(globalSettings.batteryOptimizationMode)
        uiStyleIndex = UiStyle.entries.indexOf(UiPrefs.getUiStyle(context)).coerceAtLeast(0)
        levelIndex = logLevelToIndex(globalSettings.logLevel)
    }

    fun hookTypeItems(): List<String> = buildList {
        add("Auto")
        hookStatus?.availableHookTypes?.mapTo(this, ::hookTypeLabel)
    }

    fun onFreezerModeSelected(
        scope: CoroutineScope,
        index: Int,
        frozenUnavailableText: String,
        uidUnavailableText: String,
    ) {
        val previousMode = globalSettings.freezerMode
        val previousIndex = freezerModeIndex
        scope.launch {
            val (uidAvailable, frozenAvailable) = withContext(Dispatchers.IO) {
                RootFreezerRepository.isUidFreezerAvailable() to RootFreezerRepository.isFrozenFreezerAvailable()
            }
            val (mode, available) = when (index) {
                0 -> GlobalSettings.FREEZER_MODE_UID to uidAvailable
                1 -> GlobalSettings.FREEZER_MODE_FROZEN to frozenAvailable
                else -> return@launch
            }

            if (!available) {
                showToast(if (index == 1) frozenUnavailableText else uidUnavailableText)
                return@launch
            }

            freezerModeIndex = index
            globalSettings.freezerMode = mode
            saveGlobalSettingsAsync("冻结模式更新失败") {
                globalSettings.freezerMode = previousMode
                freezerModeIndex = previousIndex
            }
        }
    }

    fun onBatteryOptimizationModeSelected(scope: CoroutineScope, index: Int, errorText: String) {
        val changeId = ++batteryOptimizationModeChangeId
        val previousMode = globalSettings.batteryOptimizationMode
        val previousIndex = batteryOptimizationModeIndex
        batteryOptimizationModeIndex = index
        globalSettings.batteryOptimizationMode = indexToBatteryOptMode(index)
        RootConfigSaveScope.saveGlobalSettingsAndThen(
            defaultError = errorText,
            onSuccess = {
                if (changeId != batteryOptimizationModeChangeId) return@saveGlobalSettingsAndThen
                scope.launch {
                    val success = withContext(Dispatchers.IO) {
                        if (GlobalSettings.BATTERY_OPT_MODE_DISABLED.equals(globalSettings.batteryOptimizationMode)) {
                            BatteryOptimizationBinder.getInstance()?.clearBatteryOptimizationPendingSync()
                            true
                        } else {
                            BatteryOptimizationBinder.getInstance()?.syncBatteryOptimizationWhitelist() == true
                        }
                    }
                    if (changeId != batteryOptimizationModeChangeId) return@launch
                    if (!success) {
                        globalSettings.batteryOptimizationMode = previousMode
                        batteryOptimizationModeIndex = previousIndex
                        RootConfigSaveScope.saveGlobalSettingsAsync(errorText)
                        showToast(errorText)
                    }
                    AppListRepository.notifyConfigChanged()
                }
            },
            onFailed = {
                if (changeId != batteryOptimizationModeChangeId) return@saveGlobalSettingsAndThen
                globalSettings.batteryOptimizationMode = previousMode
                batteryOptimizationModeIndex = previousIndex
                AppListRepository.notifyConfigChanged()
                showToast(errorText)
            },
        )
    }

    fun onHookTypeSelected(
        items: List<String>,
        index: Int,
        indexState: MutableIntState,
        errorText: String,
        restartText: String,
    ) {
        val selected = hookTypeValue(items[index])
        val previous = globalSettings.hookType
        val previousIndex = indexState.intValue
        indexState.intValue = index
        globalSettings.hookType = selected
        saveGlobalSettingsAsync(errorText) {
            globalSettings.hookType = previous
            indexState.intValue = previousIndex
        }
        showToast(restartText)
    }

    fun commitFreezeDelay() {
        val previous = globalSettings.freezeDelay
        globalSettings.freezeDelay = freezeDelay.toInt().coerceAtLeast(1)
        saveGlobalSettingsAsync("冻结延迟更新失败") {
            globalSettings.freezeDelay = previous
            freezeDelay = previous.toFloat()
        }
    }

    fun commitWakeFreezeDelay() {
        val previous = globalSettings.wakeFreezeDelay
        globalSettings.wakeFreezeDelay = wakeFreezeDelay.toInt().coerceIn(1, 120)
        saveGlobalSettingsAsync("唤醒冻结延迟更新失败") {
            globalSettings.wakeFreezeDelay = previous
            wakeFreezeDelay = previous.toFloat()
        }
    }

    fun commitNetworkSpeedThreshold() {
        val previous = globalSettings.networkSpeedThreshold
        globalSettings.networkSpeedThreshold = snapSpeedThreshold(networkSpeedThreshold).toInt()
            .coerceIn(NETWORK_SPEED_THRESHOLD_MIN, NETWORK_SPEED_THRESHOLD_MAX)
        saveGlobalSettingsAsync("网速识别阈值更新失败") {
            globalSettings.networkSpeedThreshold = previous
            networkSpeedThreshold = previous.toFloat()
        }
    }

    fun onLogLevelSelected(index: Int) {
        val previous = globalSettings.logLevel
        levelIndex = index
        globalSettings.logLevel = indexToLogLevel(index)
        saveGlobalSettingsAsync("日志级别更新失败") {
            globalSettings.logLevel = previous
            levelIndex = logLevelToIndex(previous)
        }
    }

    fun onUpdateChannelSelected(context: Context, index: Int) {
        if (index == 1) {
            showCiChannelConfirm = true
        } else {
            updateChannelIndex = index
            UpdateChecker.setUpdateChannel(context, UpdateChecker.CHANNEL_RELEASE)
        }
    }

    fun confirmCiChannel(context: Context) {
        showCiChannelConfirm = false
        updateChannelIndex = 1
        UpdateChecker.setUpdateChannel(context, UpdateChecker.CHANNEL_CI)
    }

    fun dismissCiChannelConfirm() {
        showCiChannelConfirm = false
    }

    fun requestClearConfig() {
        if (!clearingConfig) {
            showClearConfigConfirm = true
        }
    }

    fun dismissClearConfigConfirm() {
        showClearConfigConfirm = false
    }

    fun confirmClearConfig(context: Context, successText: String, failedText: String) {
        if (clearingConfig) return
        showClearConfigConfirm = false
        clearingConfig = true
        val appContext = context.applicationContext
        RootConfigSaveScope.resetConfigAndThen(
            defaultError = failedText,
            onSuccess = {
                clearingConfig = false
                reloadAfterRestore(appContext)
                showToast(successText)
            },
            onFailed = { error ->
                clearingConfig = false
                showToast(error)
            },
        )
    }
}

class SettingsOptionLists(
    val freezerModeItems: List<String>,
    val batteryOptimizationModeItems: List<String>,
    val navItems: List<String>,
    val uiStyleItems: List<String>,
    val themeItems: List<String>,
    val keyColorItems: List<String>,
    val colorSpecItems: List<String>,
    val paletteStyleItems: List<String>,
    val updateChannelItems: List<String>,
    val levelItems: List<String>,
)

class SettingsScreenState(
    val holder: SettingsStateHolder,
    val lists: SettingsOptionLists,
)

@Composable
fun rememberSettingsScreenState(
    showToast: (String) -> Unit = AppContext::showToast,
): SettingsScreenState {
    val context = LocalContext.current
    val holder = remember {
        SettingsStateHolder(
            context = context,
            globalSettings = GlobalVars.globalSettings ?: GlobalSettings().also { GlobalVars.globalSettings = it },
            showToast = showToast,
        )
    }
    LaunchedEffect(Unit) {
        holder.loadHookStatus()
    }
    val lists = SettingsOptionLists(
        freezerModeItems = listOf(
            stringResource(R.string.freezer_mode_uid),
            stringResource(R.string.freezer_mode_frozen),
        ),
        batteryOptimizationModeItems = listOf(
            stringResource(R.string.battery_optimization_mode_app),
            stringResource(R.string.battery_optimization_mode_disabled),
        ),
        navItems = listOf(
            stringResource(R.string.normal),
            stringResource(R.string.floating),
            stringResource(R.string.apple_floating),
        ),
        uiStyleItems = UiStyle.entries.map { stringResource(it.labelRes) },
        themeItems = listOf(
            stringResource(R.string.theme_follow_system),
            stringResource(R.string.theme_light),
            stringResource(R.string.theme_dark),
            stringResource(R.string.theme_monet_system),
            stringResource(R.string.theme_monet_light),
            stringResource(R.string.theme_monet_dark),
        ),
        keyColorItems = listOf(stringResource(R.string.theme_key_color_default)) + KeyColors.map { it.first },
        colorSpecItems = AppColorSpec.entries.map(::themeColorSpecLabel),
        paletteStyleItems = AppPaletteStyle.entries.map(::themePaletteStyleLabel),
        updateChannelItems = listOf(
            stringResource(R.string.update_channel_release),
            stringResource(R.string.update_channel_ci),
        ),
        levelItems = listOf(
            stringResource(R.string.log_close),
            stringResource(R.string.log_info),
            stringResource(R.string.log_debug),
        ),
    )
    return SettingsScreenState(holder, lists)
}

@Composable
fun rememberHookTypeIndex(holder: SettingsStateHolder, items: List<String>): MutableIntState {
    val snapshot = holder.hookStatus
    val configVersion = holder.configVersion
    return remember(snapshot, configVersion) {
        mutableIntStateOf(
            items.indexOfFirst {
                it == hookTypeLabel(holder.globalSettings.hookType)
            }.coerceAtLeast(0)
        )
    }
}

class SettingsBackupLaunchers(
    val backupFileName: String,
    val launchBackup: (String) -> Unit,
    val launchRestore: () -> Unit,
)

@Composable
fun rememberSettingsBackupLaunchers(holder: SettingsStateHolder): SettingsBackupLaunchers {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val backupSuccessText = stringResource(R.string.backup_success)
    val backupFailedText = stringResource(R.string.backup_failed)
    val restoreSuccessText = stringResource(R.string.restore_success)
    val restoreSuccessReloadFailedText = stringResource(R.string.restore_success_reload_failed)
    val restoreFailedApplyText = stringResource(R.string.restore_failed_apply)
    val restoreFailedOpenText = stringResource(R.string.restore_failed_open)
    val restoreFailedStructureText = stringResource(R.string.restore_failed_structure)
    val restoreFailedRequiredFilesText = stringResource(R.string.restore_failed_required_files)
    val restoreFailedJsonText = stringResource(R.string.restore_failed_json)
    val restoreFailedIoText = stringResource(R.string.restore_failed_io)
    val restoreFailedUnknownText = stringResource(R.string.restore_failed_unknown)

    val backupFileName = remember {
        val time = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.getDefault()).format(Date())
        "cirno-config-backup-$time.zip"
    }

    val backupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/zip")
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val message = withContext(Dispatchers.IO) {
                val globalJson = RootConfigRepository.getGlobalSettingsJsonOrNull()
                val applicationJson = RootConfigRepository.getApplicationSettingsJsonOrNull()
                if (globalJson == null || applicationJson == null) {
                    return@withContext RootConfigRepository.getLastErrorOrDefault(backupFailedText)
                }
                try {
                    ConfigBackupZipUtils.writeBackupZip(context.contentResolver, uri, globalJson, applicationJson)
                    backupSuccessText
                } catch (error: Throwable) {
                    Diagnostics.warnUi("ui side 配置备份失败", error)
                    backupFailedText
                }
            }
            AppContext.showToast(message)
        }
    }

    val restoreLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val (message, restored) = withContext(Dispatchers.IO) {
                try {
                    val restored = ConfigBackupZipUtils.readAndValidateBackupZip(context.contentResolver, uri)
                    val applied = RootConfigRepository.applySettingsJson(restored.globalJson, restored.applicationJson)
                    if (!applied) {
                        return@withContext RootConfigRepository.getLastErrorOrDefault(restoreFailedApplyText) to false
                    }
                    if (!RootConfigRepository.loadIntoMemory()) {
                        return@withContext restoreSuccessReloadFailedText to false
                    }
                    restoreSuccessText to true
                } catch (e: ConfigBackupZipUtils.RestoreException) {
                    when (e.error) {
                        ConfigBackupZipUtils.RestoreError.OPEN_INPUT_FAILED -> restoreFailedOpenText
                        ConfigBackupZipUtils.RestoreError.INVALID_ZIP_STRUCTURE -> restoreFailedStructureText
                        ConfigBackupZipUtils.RestoreError.MISSING_REQUIRED_FILES -> restoreFailedRequiredFilesText
                        ConfigBackupZipUtils.RestoreError.INVALID_JSON -> restoreFailedJsonText
                        ConfigBackupZipUtils.RestoreError.IO_ERROR -> restoreFailedIoText
                    } to false
                } catch (error: Throwable) {
                    Diagnostics.warnUi("ui side 配置恢复失败", error)
                    restoreFailedUnknownText to false
                }
            }
            if (restored) {
                holder.reloadAfterRestore(context)
            }
            AppContext.showToast(message)
        }
    }

    return SettingsBackupLaunchers(
        backupFileName = backupFileName,
        launchBackup = backupLauncher::launch,
        launchRestore = { restoreLauncher.launch(arrayOf("application/zip", "application/octet-stream")) },
    )
}
