package io.github.adkimsm.cirno.ui.core.feature

import android.content.Context
import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import io.github.adkimsm.cirno.BuildConfig
import io.github.adkimsm.cirno.GlobalVars
import io.github.adkimsm.cirno.R
import io.github.adkimsm.cirno.configs.settings.GlobalSettings
import io.github.adkimsm.cirno.ui.core.utils.ApkInstaller
import io.github.adkimsm.cirno.ui.core.utils.AppContext
import io.github.adkimsm.cirno.ui.core.utils.HookStatusRepository
import io.github.adkimsm.cirno.ui.core.utils.ModuleStatus
import io.github.adkimsm.cirno.ui.core.utils.RootConfigRepository
import io.github.adkimsm.cirno.ui.core.utils.RootFreezerRepository
import io.github.adkimsm.cirno.ui.core.utils.UpdateChecker
import io.github.adkimsm.cirno.ui.core.utils.UpdateResult
import io.github.adkimsm.cirno.ui.core.utils.WindowUtils
import io.github.adkimsm.cirno.ui.core.utils.XposedServiceStatus
import io.github.adkimsm.cirno.utils.VersionUtils
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class InfoHookStatusState(
    val connecting: Boolean = true,
    val statusBinderAvailable: Boolean = false,
    val hasError: Boolean = false,
    val freezerAvailable: Boolean = true,
    val frozenInitFailed: Boolean = false,
    val hookVersion: String? = null,
    val hookFingerprint: String? = null,
    val hookType: String? = null,
)

enum class InfoBannerKind {
    VersionMismatch,
    FoolsDay,
    NotActive,
    MissingScope,
    InternalError,
    FreezerUnavailable,
    FrozenInitFailed,
    Connecting,
}

enum class InfoBannerTone {
    Warning,
    Info,
}

data class InfoBannerSpec(
    val kind: InfoBannerKind,
    val tone: InfoBannerTone,
)

data class InfoStatusBanner(
    val text: String,
    val tone: InfoBannerTone,
)

data class InfoDeviceSummary(
    val managerVersion: String,
    val hookType: String,
    val androidVersion: String,
    val xposedVersion: String,
    val systemFingerprint: String,
)

/**
 * 优先用 hook 指纹判断是否需要重启：纯 UI 更新指纹不变，不显示"请重启"。
 * hook 侧未上报指纹（旧版 hook）时兜底用 hookVersion 比较。
 */
fun isHookVersionMismatch(
    active: Boolean,
    binderState: InfoHookStatusState,
    localFingerprint: String = BuildConfig.HOOK_FINGERPRINT,
    localVersionName: String = BuildConfig.VERSION_NAME,
): Boolean {
    if (!active || binderState.connecting || !binderState.statusBinderAvailable) {
        return false
    }
    val hookFingerprint = binderState.hookFingerprint
    return if (hookFingerprint != null) {
        hookFingerprint != localFingerprint
    } else {
        binderState.hookVersion != null && binderState.hookVersion != localVersionName
    }
}

fun resolveInfoBannerSpecs(
    active: Boolean,
    binderState: InfoHookStatusState,
    missingRequiredScopes: List<String>,
    includeFoolsDay: Boolean = false,
    localFingerprint: String = BuildConfig.HOOK_FINGERPRINT,
    localVersionName: String = BuildConfig.VERSION_NAME,
): List<InfoBannerSpec> = buildList {
    val versionMismatch = isHookVersionMismatch(
        active = active,
        binderState = binderState,
        localFingerprint = localFingerprint,
        localVersionName = localVersionName,
    )
    if (versionMismatch) {
        add(InfoBannerSpec(InfoBannerKind.VersionMismatch, InfoBannerTone.Warning))
    } else {
        if (includeFoolsDay) {
            add(InfoBannerSpec(InfoBannerKind.FoolsDay, InfoBannerTone.Warning))
        }
        if (!active) {
            add(InfoBannerSpec(InfoBannerKind.NotActive, InfoBannerTone.Warning))
        }
        if (active && missingRequiredScopes.isNotEmpty()) {
            add(InfoBannerSpec(InfoBannerKind.MissingScope, InfoBannerTone.Warning))
        }
        if (!binderState.connecting && binderState.hasError) {
            add(InfoBannerSpec(InfoBannerKind.InternalError, InfoBannerTone.Warning))
        }
        if (!binderState.connecting && active && binderState.statusBinderAvailable && !binderState.freezerAvailable) {
            add(InfoBannerSpec(InfoBannerKind.FreezerUnavailable, InfoBannerTone.Warning))
        }
        if (!binderState.connecting && active && binderState.statusBinderAvailable && binderState.frozenInitFailed) {
            add(InfoBannerSpec(InfoBannerKind.FrozenInitFailed, InfoBannerTone.Warning))
        }
    }
    if (binderState.connecting) {
        add(InfoBannerSpec(InfoBannerKind.Connecting, InfoBannerTone.Info))
    }
}

@Composable
fun resolveInfoStatusBanners(
    active: Boolean,
    binderState: InfoHookStatusState,
    missingRequiredScopes: List<String>,
    includeFoolsDay: Boolean = false,
): List<InfoStatusBanner> {
    val androidScopeLabel = stringResource(R.string.scope_android)
    val systemUiScopeLabel = stringResource(R.string.scope_systemui)
    val missingScopeLabels = missingRequiredScopes.joinToString(separator = ", ") { scope ->
        when (scope) {
            "system" -> androidScopeLabel
            else -> systemUiScopeLabel
        }
    }
    val specs = resolveInfoBannerSpecs(
        active = active,
        binderState = binderState,
        missingRequiredScopes = missingRequiredScopes,
        includeFoolsDay = includeFoolsDay,
    )
    return specs.map { spec ->
        val text = when (spec.kind) {
            InfoBannerKind.VersionMismatch -> stringResource(R.string.module_version_mismatch)
            InfoBannerKind.FoolsDay -> stringResource(R.string.fools_day)
            InfoBannerKind.NotActive -> stringResource(R.string.not_active)
            InfoBannerKind.MissingScope -> stringResource(R.string.scope_not_running, missingScopeLabels)
            InfoBannerKind.InternalError -> stringResource(R.string.internal_error)
            InfoBannerKind.FreezerUnavailable -> stringResource(R.string.freezer_v2_unavailable)
            InfoBannerKind.FrozenInitFailed -> stringResource(R.string.frozen_cgroup_init_failed)
            InfoBannerKind.Connecting -> stringResource(R.string.connecting_hint)
        }
        InfoStatusBanner(text = text, tone = spec.tone)
    }
}

@Composable
fun buildInfoDeviceSummary(
    working: Boolean,
    hookType: String?,
    xposedServiceStatus: ModuleStatus,
): InfoDeviceSummary {
    val unknown = stringResource(R.string.unknown)
    val androidVersion = if (Build.VERSION.PREVIEW_SDK_INT != 0) {
        "${Build.VERSION.CODENAME} Preview (API ${Build.VERSION.PREVIEW_SDK_INT}/${Build.VERSION.SDK_INT})"
    } else {
        "${VersionUtils.getAndroidVersion()} (API ${Build.VERSION.SDK_INT})"
    }
    val xposedVersion = if (xposedServiceStatus.frameworkVersion.isNotEmpty()) {
        "${xposedServiceStatus.frameworkName} ${xposedServiceStatus.frameworkVersion}, API ${xposedServiceStatus.apiVersion}"
    } else {
        unknown
    }
    return InfoDeviceSummary(
        managerVersion = "v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}-${BuildConfig.BUILD_TIME})",
        hookType = if (working && hookType != null) hookType else unknown,
        androidVersion = androidVersion,
        xposedVersion = xposedVersion,
        systemFingerprint = Build.FINGERPRINT,
    )
}

class InfoScreenStateHolder {
    var binderState by mutableStateOf(InfoHookStatusState())
    var updateResult by mutableStateOf<UpdateResult?>(null)
    var showUpdateDialog by mutableStateOf(false)
    var isCheckingUpdate by mutableStateOf(false)

    fun dismissUpdateDialog() {
        showUpdateDialog = false
    }

    fun startUpdateCheck() {
        isCheckingUpdate = true
    }
}

class HotReloadStateHolder(
    private val unsupportedText: String,
    private val noTargetsText: String,
    private val failedText: String,
    private val submittedText: String,
) {
    var showConfirmDialog by mutableStateOf(false)
    var resultMessage by mutableStateOf<String?>(null)

    fun requestHotReload() {
        showConfirmDialog = true
    }

    fun dismissConfirmDialog() {
        showConfirmDialog = false
    }

    fun dismissResultDialog() {
        resultMessage = null
    }

    fun confirmHotReload() {
        showConfirmDialog = false
        XposedServiceStatus.hotReloadRunningTargets { outcome ->
            resultMessage = when {
                !outcome.supported -> unsupportedText
                outcome.error != null -> failedText.format(outcome.error)
                outcome.targetCount == 0 -> noTargetsText
                else -> submittedText.format(outcome.results.joinToString(separator = "\n"))
            }
        }
    }
}

@Composable
fun rememberHotReloadState(): HotReloadStateHolder {
    val unsupportedText = stringResource(R.string.hot_reload_unsupported)
    val noTargetsText = stringResource(R.string.hot_reload_no_targets)
    val failedText = stringResource(R.string.hot_reload_failed)
    val submittedText = stringResource(R.string.hot_reload_submitted)
    return remember(unsupportedText, noTargetsText, failedText, submittedText) {
        HotReloadStateHolder(
            unsupportedText = unsupportedText,
            noTargetsText = noTargetsText,
            failedText = failedText,
            submittedText = submittedText,
        )
    }
}

class UpdateDownloadStateHolder(
    private val context: Context,
    private val scope: CoroutineScope,
    val updateResult: UpdateResult,
    private val onDismissRequest: () -> Unit,
) {
    var dontRemind by mutableStateOf(false)
    var showDownloadDialog by mutableStateOf(false)
        private set
    var downloadProgress by mutableIntStateOf(0)
        private set

    fun toggleDontRemind(checked: Boolean = !dontRemind) {
        dontRemind = checked
    }

    fun dismissLater() {
        if (dontRemind) {
            UpdateChecker.markSkipped(context, updateResult.versionName)
        }
        onDismissRequest()
    }

    fun dismissWithoutSkip() {
        onDismissRequest()
    }

    fun startDownloadAndInstall() {
        if (dontRemind) {
            UpdateChecker.markSkipped(context, updateResult.versionName)
        }
        showDownloadDialog = true
        downloadProgress = 0
        scope.launch {
            ApkInstaller.downloadAndInstall(
                context = context,
                url = updateResult.downloadUrl,
                onProgress = { progress ->
                    downloadProgress = progress
                },
                onComplete = {
                    showDownloadDialog = false
                    onDismissRequest()
                },
                onError = { message ->
                    showDownloadDialog = false
                    AppContext.showToast(message)
                    onDismissRequest()
                },
            )
        }
    }
}

@Composable
fun rememberUpdateDownloadState(
    updateResult: UpdateResult,
    onDismissRequest: () -> Unit,
): UpdateDownloadStateHolder {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    return remember(updateResult.versionName, updateResult.downloadUrl) {
        UpdateDownloadStateHolder(
            context = context,
            scope = scope,
            updateResult = updateResult,
            onDismissRequest = onDismissRequest,
        )
    }
}

private fun snapshotToInfoState(snapshot: HookStatusRepository.HookStatusSnapshot): InfoHookStatusState {
    val frozenModeSelected = RootConfigRepository.ensureLoadedIntoMemory() &&
        GlobalVars.globalSettings?.freezerMode == GlobalSettings.FREEZER_MODE_FROZEN
    var frozenInitFailed = snapshot.frozenInitFailed && frozenModeSelected
    if (frozenInitFailed && RootFreezerRepository.repairFrozenCgroups()) {
        frozenInitFailed = false
    }
    return InfoHookStatusState(
        connecting = !snapshot.statusBinderAvailable,
        statusBinderAvailable = snapshot.statusBinderAvailable,
        hasError = snapshot.hasError,
        freezerAvailable = !snapshot.statusBinderAvailable || (RootFreezerRepository.isAnyFreezerAvailable() && !snapshot.frozenCgroupFailed),
        frozenInitFailed = frozenInitFailed,
        hookVersion = snapshot.hookVersion,
        hookFingerprint = snapshot.hookFingerprint,
        hookType = snapshot.hookType,
    )
}

@Composable
fun rememberInfoScreenState(
    context: Context,
    showToast: (String) -> Unit = WindowUtils::showToast,
): InfoScreenStateHolder {
    val holder = remember { InfoScreenStateHolder() }
    val binderChecked = XposedServiceStatus.state.value.binderChecked

    LaunchedEffect(Unit) {
        holder.binderState = withContext(Dispatchers.IO) {
            snapshotToInfoState(HookStatusRepository.loadHookStatusSnapshot())
        }
        val result = UpdateChecker.checkForUpdate(context)
        if (result != null && !UpdateChecker.isSkipped(context, result.versionName)) {
            holder.updateResult = result
            holder.showUpdateDialog = true
        }
    }

    LaunchedEffect(binderChecked) {
        if (!binderChecked) return@LaunchedEffect
        holder.binderState = withContext(Dispatchers.IO) {
            snapshotToInfoState(HookStatusRepository.loadHookStatusSnapshot())
        }
    }

    LaunchedEffect(holder.isCheckingUpdate) {
        if (!holder.isCheckingUpdate) return@LaunchedEffect
        val result = UpdateChecker.checkForUpdate(context)
        holder.isCheckingUpdate = false
        if (result == null) {
            showToast(context.getString(R.string.update_already_latest))
        } else {
            holder.updateResult = result
            holder.showUpdateDialog = true
        }
    }

    return holder
}
