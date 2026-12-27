package io.github.adkimsm.cirno.ui.style.material.page

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AcUnit
import androidx.compose.material.icons.rounded.Alarm
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Backup
import androidx.compose.material.icons.rounded.BatterySaver
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.ColorLens
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Style
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.adkimsm.cirno.BuildConfig
import io.github.adkimsm.cirno.R
import io.github.adkimsm.cirno.ui.core.feature.NETWORK_SPEED_THRESHOLD_MAX
import io.github.adkimsm.cirno.ui.core.feature.NETWORK_SPEED_THRESHOLD_MIN
import io.github.adkimsm.cirno.ui.core.feature.formatSpeedThreshold
import io.github.adkimsm.cirno.ui.core.feature.rememberHookTypeIndex
import io.github.adkimsm.cirno.ui.core.feature.rememberSettingsBackupLaunchers
import io.github.adkimsm.cirno.ui.core.feature.rememberSettingsScreenState
import io.github.adkimsm.cirno.ui.core.feature.snapSpeedThreshold
import io.github.adkimsm.cirno.ui.core.style.KeyColors
import io.github.adkimsm.cirno.ui.core.style.LocalUpdateAppState
import io.github.adkimsm.cirno.ui.core.utils.AnimatedExpand
import io.github.adkimsm.cirno.ui.core.utils.UiPrefs
import io.github.adkimsm.cirno.ui.style.material.component.MaterialActionItem
import io.github.adkimsm.cirno.ui.style.material.component.MaterialDropdownItem
import io.github.adkimsm.cirno.ui.style.material.component.MaterialPageScaffold
import io.github.adkimsm.cirno.ui.style.material.component.MaterialSettingsSection
import io.github.adkimsm.cirno.ui.style.material.component.MaterialSliderItem

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MaterialSettingsPage(
    active: Boolean,
    padding: PaddingValues,
) {
    val context = LocalContext.current
    val updateAppState = LocalUpdateAppState.current
    val scope = rememberCoroutineScope()
    val screenState = rememberSettingsScreenState()
    val holder = screenState.holder
    val lists = screenState.lists
    val backup = rememberSettingsBackupLaunchers(holder)

    val batteryOptimizationUpdateFailedText = stringResource(R.string.battery_optimization_update_failed)
    val freezerModeFrozenUnavailableText = stringResource(R.string.freezer_mode_frozen_unavailable)
    val freezerModeUidUnavailableText = stringResource(R.string.freezer_mode_uid_unavailable)
    val hookTypeErrorText = stringResource(R.string.error)
    val hookTypeRestartText = stringResource(R.string.hook_type_changed_restart)
    val clearConfigSuccessText = stringResource(R.string.clear_config_success)
    val clearConfigFailedText = stringResource(R.string.clear_config_failed)
    val keyColorPreviews = remember { listOf<Color?>(null) + KeyColors.map { it.second } }

    val freezeGroupTitle = stringResource(R.string.settings_freeze_group)
    val freezerModeTitle = stringResource(R.string.freezer_mode)
    val batteryOptModeTitle = stringResource(R.string.battery_optimization_mode)
    val freezeDelayTitle = stringResource(R.string.interval_freeze_delay)
    val wakeFreezeDelayTitle = stringResource(R.string.wake_freeze_delay)
    val networkSpeedTitle = stringResource(R.string.network_speed_threshold)
    val hookTypeTitle = stringResource(R.string.hook_type)

    val uiGroupTitle = stringResource(R.string.settings_ui_group)
    val uiStyleTitle = stringResource(R.string.ui_style)
    val updateChannelTitle = stringResource(R.string.update_channel)
    val themeModeTitle = stringResource(R.string.theme_mode)
    val themeKeyColorTitle = stringResource(R.string.theme_key_color)
    val themeColorSpecTitle = stringResource(R.string.theme_color_spec)
    val themePaletteStyleTitle = stringResource(R.string.theme_palette_style)

    val logGroupTitle = stringResource(R.string.settings_log_group)
    val logLevelTitle = stringResource(R.string.log_level)

    val backupGroupTitle = stringResource(R.string.settings_backup_group)
    val backupConfigTitle = stringResource(R.string.backup_config)
    val backupConfigDesc = stringResource(R.string.backup_config_desc)
    val restoreConfigTitle = stringResource(R.string.restore_config)
    val restoreConfigDesc = stringResource(R.string.restore_config_desc)
    val clearConfigTitle = stringResource(R.string.clear_config)
    val clearConfigDesc = stringResource(R.string.clear_config_desc)

    val hookTypeItems = holder.hookTypeItems()
    val hookTypeIndex = rememberHookTypeIndex(holder, hookTypeItems)

    MaterialPageScaffold(
        title = stringResource(R.string.settings),
        subtitle = "v${BuildConfig.VERSION_NAME}",
        padding = padding,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        if (active) {
            item(key = "freeze_group") {
                MaterialSettingsSection(title = freezeGroupTitle) {
                    MaterialDropdownItem(
                        icon = Icons.Rounded.AcUnit,
                        title = freezerModeTitle,
                        items = lists.freezerModeItems,
                        selectedIndex = holder.freezerModeIndex,
                    ) {
                        holder.onFreezerModeSelected(
                            scope,
                            it,
                            freezerModeFrozenUnavailableText,
                            freezerModeUidUnavailableText,
                        )
                    }
                    MaterialDropdownItem(
                        icon = Icons.Rounded.BatterySaver,
                        title = batteryOptModeTitle,
                        items = lists.batteryOptimizationModeItems,
                        selectedIndex = holder.batteryOptimizationModeIndex,
                    ) {
                        holder.onBatteryOptimizationModeSelected(scope, it, batteryOptimizationUpdateFailedText)
                    }
                    MaterialSliderItem(
                        icon = Icons.Rounded.Timer,
                        title = freezeDelayTitle,
                        valueText = "${holder.freezeDelay.toInt()} s",
                        value = holder.freezeDelay,
                        valueRange = 1f..30f,
                        steps = 28,
                        onValueChange = { holder.freezeDelay = it },
                        onValueFinished = { holder.commitFreezeDelay() },
                    )
                    MaterialSliderItem(
                        icon = Icons.Rounded.Alarm,
                        title = wakeFreezeDelayTitle,
                        valueText = "${holder.wakeFreezeDelay.toInt()} s",
                        value = holder.wakeFreezeDelay,
                        valueRange = 1f..120f,
                        steps = 118,
                        onValueChange = { holder.wakeFreezeDelay = it },
                        onValueFinished = { holder.commitWakeFreezeDelay() },
                    )
                    MaterialSliderItem(
                        icon = Icons.Rounded.Speed,
                        title = networkSpeedTitle,
                        valueText = formatSpeedThreshold(holder.networkSpeedThreshold.toInt()),
                        value = holder.networkSpeedThreshold,
                        valueRange = NETWORK_SPEED_THRESHOLD_MIN.toFloat()..NETWORK_SPEED_THRESHOLD_MAX.toFloat(),
                        steps = 0,
                        onValueChange = { holder.networkSpeedThreshold = snapSpeedThreshold(it) },
                        onValueFinished = { holder.commitNetworkSpeedThreshold() },
                    )
                    MaterialDropdownItem(
                        icon = Icons.Rounded.Hub,
                        title = hookTypeTitle,
                        items = hookTypeItems,
                        selectedIndex = hookTypeIndex.intValue,
                    ) {
                        holder.onHookTypeSelected(
                            hookTypeItems,
                            it,
                            hookTypeIndex,
                            hookTypeErrorText,
                            hookTypeRestartText,
                        )
                    }
                }
            }
        }

        item(key = "ui_group") {
            MaterialSettingsSection(title = uiGroupTitle) {
                MaterialDropdownItem(
                    icon = Icons.Rounded.Style,
                    title = uiStyleTitle,
                    items = lists.uiStyleItems,
                    selectedIndex = holder.uiStyleIndex,
                ) {
                    holder.onUiStyleSelected(context, it, updateAppState)
                }
                MaterialDropdownItem(
                    icon = Icons.Rounded.SystemUpdate,
                    title = updateChannelTitle,
                    items = lists.updateChannelItems,
                    selectedIndex = holder.updateChannelIndex,
                ) {
                    holder.onUpdateChannelSelected(context, it)
                }
                MaterialDropdownItem(
                    icon = Icons.Rounded.DarkMode,
                    title = themeModeTitle,
                    items = lists.themeItems,
                    selectedIndex = holder.themeIndex,
                ) {
                    holder.themeIndex = it
                    UiPrefs.setColorMode(context, it)
                    updateAppState { state -> state.copy(colorMode = it) }
                }
            }
            AnimatedExpand(visible = holder.themeIndex in 3..5) {
                MaterialSettingsSection(modifier = Modifier.padding(top = 8.dp)) {
                    MaterialDropdownItem(
                        icon = Icons.Rounded.ColorLens,
                        title = themeKeyColorTitle,
                        items = lists.keyColorItems,
                        selectedIndex = holder.keyColorIndex,
                        colorPreviews = keyColorPreviews,
                    ) {
                        holder.keyColorIndex = it
                        UiPrefs.setThemeKeyColor(context, it)
                        updateAppState { state -> state.copy(themeKeyColor = it) }
                    }
                    MaterialDropdownItem(
                        icon = Icons.Rounded.AutoAwesome,
                        title = themeColorSpecTitle,
                        items = lists.colorSpecItems,
                        selectedIndex = holder.colorSpecIndex,
                    ) {
                        holder.colorSpecIndex = it
                        UiPrefs.setThemeColorSpec(context, it)
                        updateAppState { state -> state.copy(themeColorSpec = it) }
                    }
                    MaterialDropdownItem(
                        icon = Icons.Rounded.Palette,
                        title = themePaletteStyleTitle,
                        items = lists.paletteStyleItems,
                        selectedIndex = holder.paletteStyleIndex,
                    ) {
                        holder.paletteStyleIndex = it
                        UiPrefs.setThemePaletteStyle(context, it)
                        updateAppState { state -> state.copy(themePaletteStyle = it) }
                    }
                }
            }
        }

        item(key = "log_group") {
            MaterialSettingsSection(title = logGroupTitle) {
                MaterialDropdownItem(
                    icon = Icons.Rounded.BugReport,
                    title = logLevelTitle,
                    items = lists.levelItems,
                    selectedIndex = holder.levelIndex,
                ) {
                    holder.onLogLevelSelected(it)
                }
            }
        }

        if (active) {
            item(key = "backup_group") {
                MaterialSettingsSection(title = backupGroupTitle) {
                    MaterialActionItem(
                        icon = Icons.Rounded.Backup,
                        title = backupConfigTitle,
                        summary = backupConfigDesc,
                        onClick = { backup.launchBackup(backup.backupFileName) },
                    )
                    MaterialActionItem(
                        icon = Icons.Rounded.Restore,
                        title = restoreConfigTitle,
                        summary = restoreConfigDesc,
                        onClick = { backup.launchRestore() },
                    )
                    MaterialActionItem(
                        icon = Icons.Rounded.DeleteOutline,
                        title = clearConfigTitle,
                        summary = clearConfigDesc,
                        onClick = { holder.requestClearConfig() },
                    )
                }
            }
        }
    }

    if (holder.showCiChannelConfirm) {
        AlertDialog(
            onDismissRequest = { holder.dismissCiChannelConfirm() },
            icon = { Icon(imageVector = Icons.Rounded.WarningAmber, contentDescription = null) },
            title = { Text(text = stringResource(R.string.update_channel_ci_warning_title)) },
            text = { Text(text = stringResource(R.string.update_channel_ci_warning_message)) },
            dismissButton = {
                TextButton(onClick = { holder.dismissCiChannelConfirm() }) {
                    Text(text = stringResource(R.string.cancel))
                }
            },
            confirmButton = {
                Button(onClick = { holder.confirmCiChannel(context) }) {
                    Text(text = stringResource(R.string.ok))
                }
            },
        )
    }

    if (holder.showClearConfigConfirm) {
        AlertDialog(
            onDismissRequest = { holder.dismissClearConfigConfirm() },
            icon = { Icon(imageVector = Icons.Rounded.DeleteOutline, contentDescription = null) },
            title = { Text(text = stringResource(R.string.clear_config_confirm_title)) },
            text = { Text(text = stringResource(R.string.clear_config_confirm_message)) },
            dismissButton = {
                TextButton(onClick = { holder.dismissClearConfigConfirm() }) {
                    Text(text = stringResource(R.string.cancel))
                }
            },
            confirmButton = {
                Button(
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
                    onClick = {
                        holder.confirmClearConfig(
                            context = context,
                            successText = clearConfigSuccessText,
                            failedText = clearConfigFailedText,
                        )
                    },
                ) {
                    Text(text = stringResource(R.string.ok))
                }
            },
        )
    }
}
