package io.github.adkimsm.cirno.ui.page.material

import android.content.ClipData
import android.content.ClipboardManager
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Android
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Error
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.Verified
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ContainedLoadingIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import io.github.adkimsm.cirno.BuildConfig
import io.github.adkimsm.cirno.R
import io.github.adkimsm.cirno.ui.app.LocalNavigator
import io.github.adkimsm.cirno.ui.dialog.DownloadProgressDialog
import io.github.adkimsm.cirno.ui.navigation3.Route
import io.github.adkimsm.cirno.ui.page.rememberInfoScreenState
import io.github.adkimsm.cirno.ui.utils.AddOnStatusRepository
import io.github.adkimsm.cirno.ui.utils.ApkInstaller
import io.github.adkimsm.cirno.ui.utils.AppContext
import io.github.adkimsm.cirno.ui.utils.UpdateChecker
import io.github.adkimsm.cirno.ui.utils.UpdateResult
import io.github.adkimsm.cirno.ui.utils.XposedServiceStatus
import io.github.adkimsm.cirno.utils.VersionUtils

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun MaterialInfoPage(
    padding: PaddingValues,
) {
    val navigator = LocalNavigator.current
    val context = LocalContext.current
    val infoState = rememberInfoScreenState(context)
    var showHotReloadConfirm by remember { mutableStateOf(false) }
    var hotReloadResult by remember { mutableStateOf<String?>(null) }
    val unsupportedText = stringResource(R.string.hot_reload_unsupported)
    val noTargetsText = stringResource(R.string.hot_reload_no_targets)
    val failedText = stringResource(R.string.hot_reload_failed)
    val submittedText = stringResource(R.string.hot_reload_submitted)
    val xposedServiceStatus = XposedServiceStatus.state.value

    if (showHotReloadConfirm) {
        AlertDialog(
            onDismissRequest = { showHotReloadConfirm = false },
            icon = { Icon(imageVector = Icons.Rounded.Refresh, contentDescription = null) },
            title = { Text(text = stringResource(R.string.hot_reload_confirm_title)) },
            text = { Text(text = stringResource(R.string.hot_reload_confirm_message)) },
            dismissButton = {
                TextButton(onClick = { showHotReloadConfirm = false }) {
                    Text(text = stringResource(R.string.cancel))
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        showHotReloadConfirm = false
                        XposedServiceStatus.hotReloadRunningTargets { outcome ->
                            hotReloadResult = when {
                                !outcome.supported -> unsupportedText
                                outcome.error != null -> failedText.format(outcome.error)
                                outcome.targetCount == 0 -> noTargetsText
                                else -> submittedText.format(outcome.results.joinToString(separator = "\n"))
                            }
                        }
                    },
                ) {
                    Text(text = stringResource(R.string.ok))
                }
            },
        )
    }

    hotReloadResult?.let { message ->
        AlertDialog(
            onDismissRequest = { hotReloadResult = null },
            icon = { Icon(imageVector = Icons.Rounded.Info, contentDescription = null) },
            title = { Text(text = stringResource(R.string.hot_reload_result_title)) },
            text = {
                Text(
                    text = message,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(220.dp)
                        .verticalScroll(rememberScrollState()),
                    style = MaterialTheme.typography.bodyMedium,
                )
            },
            confirmButton = {
                Button(onClick = { hotReloadResult = null }) {
                    Text(text = stringResource(R.string.ok))
                }
            },
        )
    }

    infoState.updateResult?.let { result ->
        if (infoState.showUpdateDialog) {
            MaterialUpdateDialog(
                show = true,
                updateResult = result,
                onDismissRequest = { infoState.dismissUpdateDialog() },
            )
        }
    }

    val binderState = infoState.binderState
    val active = xposedServiceStatus.active
    val connecting = binderState.connecting
    val statusBinderAvailable = binderState.statusBinderAvailable
    val addOnMissing = !AddOnStatusRepository.isAddOnEnabled()
    val working = active && !connecting && !binderState.hasError && !addOnMissing
    val hookVersion = binderState.hookVersion ?: stringResource(R.string.not_running)

    val hookFingerprint = binderState.hookFingerprint
    val versionMismatch = active && !connecting && statusBinderAvailable &&
        if (hookFingerprint != null) {
            hookFingerprint != BuildConfig.HOOK_FINGERPRINT
        } else {
            binderState.hookVersion != null && binderState.hookVersion != BuildConfig.VERSION_NAME
        }

    val androidScopeLabel = stringResource(R.string.scope_android)
    val systemUiScopeLabel = stringResource(R.string.scope_systemui)
    val missingScopeLabels = xposedServiceStatus.missingRequiredScopes.joinToString(separator = ", ") { scope ->
        when (scope) {
            "system" -> androidScopeLabel
            else -> systemUiScopeLabel
        }
    }

    val banners = buildList {
        if (versionMismatch) {
            add(stringResource(R.string.module_version_mismatch) to false)
        } else {
            if (!active) {
                add(stringResource(R.string.not_active) to false)
            }
            if (active && xposedServiceStatus.missingRequiredScopes.isNotEmpty()) {
                add(stringResource(R.string.scope_not_running, missingScopeLabels) to false)
            }
            if (!connecting && binderState.hasError) {
                add(stringResource(R.string.internal_error) to false)
            }
            if (!connecting && active && statusBinderAvailable && addOnMissing) {
                add(stringResource(R.string.add_on_required_warning) to false)
            }
            if (!connecting && active && statusBinderAvailable && !binderState.freezerAvailable) {
                add(stringResource(R.string.freezer_v2_unavailable) to false)
            }
            if (!connecting && active && statusBinderAvailable && binderState.frozenInitFailed) {
                add(stringResource(R.string.frozen_cgroup_init_failed) to false)
            }
        }
        if (connecting) {
            add(stringResource(R.string.connecting_hint) to true)
        }
    }

    val managerVersionLabel = stringResource(R.string.manager_version)
    val hookTypeLabel = stringResource(R.string.hook_type)
    val hookTypeValue = if (working && binderState.hookType != null) binderState.hookType else stringResource(R.string.unknown)
    val androidVersionLabel = stringResource(R.string.android_version)
    val androidVersionValue = if (Build.VERSION.PREVIEW_SDK_INT != 0) {
        "${Build.VERSION.CODENAME} Preview (API ${Build.VERSION.PREVIEW_SDK_INT}/${Build.VERSION.SDK_INT})"
    } else {
        "${VersionUtils.getAndroidVersion()} (API ${Build.VERSION.SDK_INT})"
    }
    val xposedVersionLabel = stringResource(R.string.xposed_version)
    val xposedVersionValue = if (xposedServiceStatus.frameworkVersion.isNotEmpty()) {
        "${xposedServiceStatus.frameworkName} ${xposedServiceStatus.frameworkVersion}, API ${xposedServiceStatus.apiVersion}"
    } else {
        stringResource(R.string.unknown)
    }
    val systemFingerprintLabel = stringResource(R.string.system_fingerprint)

    val hotReloadLabel = stringResource(R.string.hot_reload)
    val checkUpdateLabel = if (infoState.isCheckingUpdate) {
        stringResource(R.string.update_checking)
    } else {
        stringResource(R.string.check_update)
    }
    val logsLabel = stringResource(R.string.home_logs)
    val logsDesc = stringResource(R.string.home_logs_desc)
    val aboutLabel = stringResource(R.string.home_about_freezer)

    MaterialPageScaffold(
        title = stringResource(R.string.app_name),
        padding = padding,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item(key = "hero_status") {
            MaterialStatusHeroCard(
                working = working,
                connecting = connecting,
                hookVersion = hookVersion,
            )
        }

        if (banners.isNotEmpty()) {
            item(key = "status_banners") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    banners.forEach { (message, isInfo) ->
                        MaterialStatusBanner(text = message, isInfo = isInfo)
                    }
                }
            }
        }

        item(key = "device_info") {
            MaterialSettingsSection {
                MaterialInfoItem(
                    icon = Icons.Rounded.Verified,
                    title = managerVersionLabel,
                    value = "v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}-${BuildConfig.BUILD_TIME})",
                )
                MaterialInfoItem(
                    icon = Icons.Rounded.Memory,
                    title = hookTypeLabel,
                    value = hookTypeValue,
                )
                MaterialInfoItem(
                    icon = Icons.Rounded.Android,
                    title = androidVersionLabel,
                    value = androidVersionValue,
                )
                MaterialInfoItem(
                    icon = Icons.Rounded.Extension,
                    title = xposedVersionLabel,
                    value = xposedVersionValue,
                )
                MaterialInfoItem(
                    icon = Icons.Rounded.Fingerprint,
                    title = systemFingerprintLabel,
                    value = Build.FINGERPRINT,
                    maxLines = 2,
                    onClick = {
                        val clipboard = context.getSystemService(ClipboardManager::class.java)
                        clipboard?.setPrimaryClip(ClipData.newPlainText(systemFingerprintLabel, Build.FINGERPRINT))
                        AppContext.showToast(Build.FINGERPRINT)
                    },
                )
            }
        }

        item(key = "quick_actions") {
            MaterialSettingsSection {
                if (xposedServiceStatus.active && xposedServiceStatus.supportsHotReload) {
                    MaterialActionItem(
                        icon = Icons.Rounded.Refresh,
                        title = hotReloadLabel,
                        onClick = { showHotReloadConfirm = true },
                    )
                }
                MaterialActionItem(
                    icon = Icons.Rounded.SystemUpdate,
                    title = checkUpdateLabel,
                    enabled = !infoState.isCheckingUpdate,
                    trailingContent = if (infoState.isCheckingUpdate) {
                        { LoadingIndicator(modifier = Modifier.size(24.dp)) }
                    } else {
                        null
                    },
                    onClick = { infoState.startUpdateCheck() },
                )
                MaterialActionItem(
                    icon = Icons.Rounded.BugReport,
                    title = logsLabel,
                    summary = logsDesc,
                    onClick = { navigator.push(Route.Log) },
                )
                MaterialActionItem(
                    icon = Icons.Rounded.Info,
                    title = aboutLabel,
                    onClick = { navigator.push(Route.About) },
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun MaterialStatusHeroCard(
    working: Boolean,
    connecting: Boolean,
    hookVersion: String,
) {
    val containerColor = when {
        connecting -> MaterialTheme.colorScheme.surfaceContainerHighest
        working -> MaterialTheme.colorScheme.primaryContainer
        else -> MaterialTheme.colorScheme.errorContainer
    }
    val contentColor = when {
        connecting -> MaterialTheme.colorScheme.onSurface
        working -> MaterialTheme.colorScheme.onPrimaryContainer
        else -> MaterialTheme.colorScheme.onErrorContainer
    }
    val badgeBg = when {
        connecting -> MaterialTheme.colorScheme.surfaceContainerHigh
        working -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.error
    }
    val badgeFg = when {
        connecting -> MaterialTheme.colorScheme.onSurfaceVariant
        working -> MaterialTheme.colorScheme.onPrimary
        else -> MaterialTheme.colorScheme.onError
    }
    val pillContainerColor = when {
        connecting -> MaterialTheme.colorScheme.surfaceContainerLow
        working -> MaterialTheme.colorScheme.surface.copy(alpha = 0.55f)
        else -> MaterialTheme.colorScheme.surface.copy(alpha = 0.55f)
    }

    MaterialSurfaceCard(
        containerColor = containerColor,
        shape = MaterialTheme.shapes.extraLarge,
        contentPadding = PaddingValues(horizontal = 22.dp, vertical = 22.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (connecting) {
                Box(
                    modifier = Modifier.size(56.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    ContainedLoadingIndicator()
                }
            } else {
                val badgeShape = if (working) {
                    MaterialShapes.Cookie9Sided.toShape()
                } else {
                    MaterialShapes.Clover4Leaf.toShape()
                }
                Box(
                    modifier = Modifier
                        .size(56.dp)
                        .clip(badgeShape)
                        .background(badgeBg),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = if (working) Icons.Rounded.CheckCircle else Icons.Rounded.Error,
                        contentDescription = null,
                        modifier = Modifier.size(28.dp),
                        tint = badgeFg,
                    )
                }
            }
            Spacer(modifier = Modifier.width(18.dp))
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = when {
                        connecting -> stringResource(R.string.connecting)
                        working -> stringResource(R.string.working)
                        else -> stringResource(R.string.error)
                    },
                    style = MaterialTheme.typography.headlineSmallEmphasized,
                    color = contentColor,
                )
                MaterialTonalPill(
                    text = hookVersion,
                    containerColor = pillContainerColor,
                    contentColor = contentColor,
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun MaterialStatusBanner(
    text: String,
    isInfo: Boolean,
) {
    val containerColor = if (isInfo) {
        MaterialTheme.colorScheme.tertiaryContainer
    } else {
        MaterialTheme.colorScheme.errorContainer
    }
    val contentColor = if (isInfo) {
        MaterialTheme.colorScheme.onTertiaryContainer
    } else {
        MaterialTheme.colorScheme.onErrorContainer
    }
    MaterialSurfaceCard(
        containerColor = containerColor,
        shape = MaterialTheme.shapes.largeIncreased,
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(
                imageVector = if (isInfo) Icons.Rounded.Sync else Icons.Rounded.WarningAmber,
                contentDescription = null,
                modifier = Modifier.padding(top = 1.dp).size(20.dp),
                tint = contentColor,
            )
            Text(
                text = text,
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodyMedium,
                color = contentColor,
            )
        }
    }
}

@Composable
private fun MaterialUpdateDialog(
    show: Boolean,
    updateResult: UpdateResult,
    onDismissRequest: () -> Unit,
) {
    if (!show) return

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var dontRemind by remember(updateResult.versionName) { mutableStateOf(false) }
    val showDownloadDialog = remember { mutableStateOf(false) }
    val downloadProgress = remember { mutableIntStateOf(0) }

    fun dismiss() {
        if (dontRemind) {
            UpdateChecker.markSkipped(context, updateResult.versionName)
        }
        onDismissRequest()
    }

    DownloadProgressDialog(
        show = showDownloadDialog.value,
        progress = downloadProgress.intValue,
    )

    AlertDialog(
        onDismissRequest = onDismissRequest,
        icon = { Icon(imageVector = Icons.Rounded.SystemUpdate, contentDescription = null) },
        title = { Text(text = stringResource(R.string.update_available)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = stringResource(R.string.update_new_version, updateResult.versionName),
                    style = MaterialTheme.typography.titleSmall,
                )
                if (!updateResult.changelog.isNullOrBlank()) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = stringResource(R.string.update_changelog),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Text(
                            text = updateResult.changelog,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(MaterialTheme.shapes.small)
                        .toggleable(
                            value = dontRemind,
                            onValueChange = { dontRemind = it },
                            role = Role.Checkbox,
                        )
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Checkbox(
                        checked = dontRemind,
                        onCheckedChange = null,
                    )
                    Text(
                        text = stringResource(R.string.update_dont_remind),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (dontRemind) {
                        UpdateChecker.markSkipped(context, updateResult.versionName)
                    }
                    showDownloadDialog.value = true
                    scope.launch {
                        ApkInstaller.downloadAndInstall(
                            context = context,
                            url = updateResult.downloadUrl,
                            onProgress = { progress ->
                                downloadProgress.intValue = progress
                            },
                            onComplete = {
                                showDownloadDialog.value = false
                                onDismissRequest()
                            },
                            onError = { message ->
                                showDownloadDialog.value = false
                                AppContext.showToast(message)
                                onDismissRequest()
                            },
                        )
                    }
                },
            ) {
                Text(text = stringResource(R.string.update_now))
            }
        },
        dismissButton = {
            TextButton(onClick = ::dismiss) {
                Text(text = stringResource(R.string.update_later))
            }
        },
    )
}
