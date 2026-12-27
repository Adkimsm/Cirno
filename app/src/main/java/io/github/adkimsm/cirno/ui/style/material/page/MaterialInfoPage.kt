package io.github.adkimsm.cirno.ui.style.material.page

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.adkimsm.cirno.R
import io.github.adkimsm.cirno.ui.core.feature.InfoBannerTone
import io.github.adkimsm.cirno.ui.core.feature.buildInfoDeviceSummary
import io.github.adkimsm.cirno.ui.core.feature.rememberHotReloadState
import io.github.adkimsm.cirno.ui.core.feature.rememberInfoScreenState
import io.github.adkimsm.cirno.ui.core.feature.resolveInfoStatusBanners
import io.github.adkimsm.cirno.ui.core.navigation.LocalNavigator
import io.github.adkimsm.cirno.ui.core.navigation.Route
import io.github.adkimsm.cirno.ui.core.utils.AppContext
import io.github.adkimsm.cirno.ui.core.utils.XposedServiceStatus
import io.github.adkimsm.cirno.ui.style.material.component.MaterialActionItem
import io.github.adkimsm.cirno.ui.style.material.component.MaterialInfoItem
import io.github.adkimsm.cirno.ui.style.material.component.MaterialPageScaffold
import io.github.adkimsm.cirno.ui.style.material.component.MaterialSettingsSection
import io.github.adkimsm.cirno.ui.style.material.component.MaterialSurfaceCard
import io.github.adkimsm.cirno.ui.style.material.dialog.MaterialUpdateDialog

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun MaterialInfoPage(
    padding: PaddingValues,
) {
    val navigator = LocalNavigator.current
    val context = LocalContext.current
    val infoState = rememberInfoScreenState(context, AppContext::showToast)
    val hotReloadState = rememberHotReloadState()
    val xposedServiceStatus = XposedServiceStatus.state.value

    if (hotReloadState.showConfirmDialog) {
        AlertDialog(
            onDismissRequest = { hotReloadState.dismissConfirmDialog() },
            icon = { Icon(imageVector = Icons.Rounded.Refresh, contentDescription = null) },
            title = { Text(text = stringResource(R.string.hot_reload_confirm_title)) },
            text = { Text(text = stringResource(R.string.hot_reload_confirm_message)) },
            dismissButton = {
                TextButton(onClick = { hotReloadState.dismissConfirmDialog() }) {
                    Text(text = stringResource(R.string.cancel))
                }
            },
            confirmButton = {
                Button(onClick = { hotReloadState.confirmHotReload() }) {
                    Text(text = stringResource(R.string.ok))
                }
            },
        )
    }

    hotReloadState.resultMessage?.let { message ->
        AlertDialog(
            onDismissRequest = { hotReloadState.dismissResultDialog() },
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
                Button(onClick = { hotReloadState.dismissResultDialog() }) {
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
    val working = active && !connecting && !binderState.hasError
    val hookVersion = binderState.hookVersion ?: stringResource(R.string.not_running)

    val banners = resolveInfoStatusBanners(
        active = active,
        binderState = binderState,
        missingRequiredScopes = xposedServiceStatus.missingRequiredScopes,
        includeFoolsDay = false,
    )
    val summary = buildInfoDeviceSummary(
        working = working,
        hookType = binderState.hookType,
        xposedServiceStatus = xposedServiceStatus,
    )

    val managerVersionLabel = stringResource(R.string.manager_version)
    val hookTypeLabel = stringResource(R.string.hook_type)
    val androidVersionLabel = stringResource(R.string.android_version)
    val xposedVersionLabel = stringResource(R.string.xposed_version)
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
                hookType = binderState.hookType,
            )
        }

        if (banners.isNotEmpty()) {
            item(key = "status_banners") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    banners.forEach { banner ->
                        MaterialStatusBanner(
                            text = banner.text,
                            isInfo = banner.tone == InfoBannerTone.Info,
                        )
                    }
                }
            }
        }

        item(key = "device_info") {
            MaterialSettingsSection {
                MaterialInfoItem(
                    icon = Icons.Rounded.Verified,
                    title = managerVersionLabel,
                    value = summary.managerVersion,
                )
                MaterialInfoItem(
                    icon = Icons.Rounded.Memory,
                    title = hookTypeLabel,
                    value = summary.hookType,
                )
                MaterialInfoItem(
                    icon = Icons.Rounded.Android,
                    title = androidVersionLabel,
                    value = summary.androidVersion,
                )
                MaterialInfoItem(
                    icon = Icons.Rounded.Extension,
                    title = xposedVersionLabel,
                    value = summary.xposedVersion,
                )
                MaterialInfoItem(
                    icon = Icons.Rounded.Fingerprint,
                    title = systemFingerprintLabel,
                    value = summary.systemFingerprint,
                    maxLines = 2,
                    onClick = {
                        val clipboard = context.getSystemService(ClipboardManager::class.java)
                        clipboard?.setPrimaryClip(ClipData.newPlainText(systemFingerprintLabel, summary.systemFingerprint))
                        AppContext.showToast(summary.systemFingerprint)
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
                        onClick = { hotReloadState.requestHotReload() },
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
    hookType: String?,
) {
    val containerColor = when {
        connecting -> MaterialTheme.colorScheme.surfaceContainerHigh
        working -> MaterialTheme.colorScheme.secondaryContainer
        else -> MaterialTheme.colorScheme.errorContainer
    }
    val contentColor = when {
        connecting -> MaterialTheme.colorScheme.onSurface
        working -> MaterialTheme.colorScheme.onSecondaryContainer
        else -> MaterialTheme.colorScheme.onErrorContainer
    }

    MaterialSurfaceCard(
        containerColor = containerColor,
        shape = MaterialTheme.shapes.largeIncreased,
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 16.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (connecting) {
                LoadingIndicator(modifier = Modifier.size(24.dp))
            } else {
                Icon(
                    imageVector = if (working) Icons.Rounded.CheckCircle else Icons.Rounded.Error,
                    contentDescription = null,
                    modifier = Modifier.size(24.dp),
                    tint = contentColor,
                )
            }
            Spacer(modifier = Modifier.width(16.dp))
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = when {
                        connecting -> stringResource(R.string.connecting)
                        working -> stringResource(R.string.working)
                        else -> stringResource(R.string.error)
                    },
                    style = MaterialTheme.typography.titleMediumEmphasized,
                    color = contentColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = hookVersion,
                    style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
                    color = contentColor.copy(alpha = 0.78f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (working && !hookType.isNullOrBlank()) {
                Spacer(modifier = Modifier.width(12.dp))
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                ) {
                    Text(
                        text = hookType,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        style = MaterialTheme.typography.labelSmallEmphasized,
                        maxLines = 1,
                    )
                }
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
