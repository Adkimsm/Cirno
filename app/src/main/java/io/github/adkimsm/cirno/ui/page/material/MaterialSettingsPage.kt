package io.github.adkimsm.cirno.ui.page.material

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Backup
import androidx.compose.material.icons.outlined.BugReport
import androidx.compose.material.icons.outlined.Dashboard
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material.icons.outlined.Update
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.adkimsm.cirno.BuildConfig
import io.github.adkimsm.cirno.R
import io.github.adkimsm.cirno.ui.app.LocalUpdateAppState
import io.github.adkimsm.cirno.ui.page.NETWORK_SPEED_THRESHOLD_MAX
import io.github.adkimsm.cirno.ui.page.NETWORK_SPEED_THRESHOLD_MIN
import io.github.adkimsm.cirno.ui.page.formatSpeedThreshold
import io.github.adkimsm.cirno.ui.page.rememberHookTypeIndex
import io.github.adkimsm.cirno.ui.page.rememberSettingsBackupLaunchers
import io.github.adkimsm.cirno.ui.page.rememberSettingsScreenState
import io.github.adkimsm.cirno.ui.page.snapSpeedThreshold
import io.github.adkimsm.cirno.ui.utils.AnimatedExpand
import io.github.adkimsm.cirno.ui.utils.UiPrefs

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

    MaterialPageScaffold(
        title = stringResource(R.string.settings),
        padding = padding,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Text(
                text = "v${BuildConfig.VERSION_NAME}",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        if (active) {
            item {
                MaterialSettingsSection(title = stringResource(R.string.settings_freeze_group)) {
                    MaterialDropdownItem(Icons.Outlined.Update, stringResource(R.string.freezer_mode), lists.freezerModeItems, holder.freezerModeIndex) {
                        holder.onFreezerModeSelected(
                            scope, it,
                            freezerModeFrozenUnavailableText,
                            freezerModeUidUnavailableText,
                        )
                    }
                    MaterialDropdownItem(Icons.Outlined.Update, stringResource(R.string.battery_optimization_mode), lists.batteryOptimizationModeItems, holder.batteryOptimizationModeIndex) {
                        holder.onBatteryOptimizationModeSelected(scope, it, batteryOptimizationUpdateFailedText)
                    }
                    MaterialSliderItem(
                        icon = Icons.Outlined.Timer,
                        title = stringResource(R.string.interval_freeze_delay),
                        valueText = "${holder.freezeDelay.toInt()} s",
                        value = holder.freezeDelay,
                        valueRange = 1f..30f,
                        steps = 28,
                        onValueChange = { holder.freezeDelay = it },
                        onValueFinished = {
                            holder.commitFreezeDelay()
                        },
                    )
                    MaterialSliderItem(
                        icon = Icons.Outlined.Update,
                        title = stringResource(R.string.wake_freeze_delay),
                        valueText = "${holder.wakeFreezeDelay.toInt()} s",
                        value = holder.wakeFreezeDelay,
                        valueRange = 1f..120f,
                        steps = 118,
                        onValueChange = { holder.wakeFreezeDelay = it },
                        onValueFinished = {
                            holder.commitWakeFreezeDelay()
                        },
                    )
                    MaterialSliderItem(
                        icon = Icons.Outlined.Speed,
                        title = stringResource(R.string.network_speed_threshold),
                        valueText = formatSpeedThreshold(holder.networkSpeedThreshold.toInt()),
                        value = holder.networkSpeedThreshold,
                        valueRange = NETWORK_SPEED_THRESHOLD_MIN.toFloat()..NETWORK_SPEED_THRESHOLD_MAX.toFloat(),
                        steps = 0,
                        onValueChange = { holder.networkSpeedThreshold = snapSpeedThreshold(it) },
                        onValueFinished = {
                            holder.commitNetworkSpeedThreshold()
                        },
                    )
                    val hookTypeItems = holder.hookTypeItems()
                    val hookTypeIndex = rememberHookTypeIndex(holder, hookTypeItems)
                    MaterialDropdownItem(Icons.Outlined.Update, stringResource(R.string.hook_type), hookTypeItems, hookTypeIndex.intValue) {
                        holder.onHookTypeSelected(
                            hookTypeItems, it, hookTypeIndex,
                            hookTypeErrorText, hookTypeRestartText,
                        )
                    }
                }
            }
            item {
                MaterialSettingsSection(title = stringResource(R.string.settings_ui_group)) {
                    MaterialDropdownItem(Icons.Outlined.Dashboard, stringResource(R.string.ui_style), lists.uiStyleItems, holder.uiStyleIndex) {
                        holder.uiStyleIndex = it
                        UiPrefs.setUiStyle(context, it)
                        updateAppState { state -> state.copy(uiStyle = it) }
                    }
                    MaterialDropdownItem(Icons.Outlined.SystemUpdate, stringResource(R.string.update_channel), lists.updateChannelItems, holder.updateChannelIndex) {
                        holder.onUpdateChannelSelected(context, it)
                    }
                    MaterialDropdownItem(Icons.Outlined.Palette, stringResource(R.string.theme_mode), lists.themeItems, holder.themeIndex) {
                        holder.themeIndex = it
                        UiPrefs.setColorMode(context, it)
                        updateAppState { state -> state.copy(colorMode = it) }
                    }
                    AnimatedExpand(visible = holder.themeIndex in 3..5) {
                        Column {
                            MaterialDropdownItem(Icons.Outlined.Palette, stringResource(R.string.theme_key_color), lists.keyColorItems, holder.keyColorIndex) {
                                holder.keyColorIndex = it
                                UiPrefs.setThemeKeyColor(context, it)
                                updateAppState { state -> state.copy(themeKeyColor = it) }
                            }
                            MaterialDropdownItem(Icons.Outlined.Palette, stringResource(R.string.theme_color_spec), lists.colorSpecItems, holder.colorSpecIndex) {
                                holder.colorSpecIndex = it
                                UiPrefs.setThemeColorSpec(context, it)
                                updateAppState { state -> state.copy(themeColorSpec = it) }
                            }
                            MaterialDropdownItem(Icons.Outlined.Palette, stringResource(R.string.theme_palette_style), lists.paletteStyleItems, holder.paletteStyleIndex) {
                                holder.paletteStyleIndex = it
                                UiPrefs.setThemePaletteStyle(context, it)
                                updateAppState { state -> state.copy(themePaletteStyle = it) }
                            }
                        }
                    }
                }
            }
        }

        item {
            MaterialSettingsSection(title = stringResource(R.string.settings_log_group)) {
                MaterialDropdownItem(Icons.Outlined.BugReport, stringResource(R.string.log_level), lists.levelItems, holder.levelIndex) {
                    holder.onLogLevelSelected(it)
                }
            }
        }

        if (active) {
            item {
                MaterialSettingsSection(title = stringResource(R.string.settings_backup_group)) {
                    MaterialActionItem(
                        icon = Icons.Outlined.Backup,
                        title = stringResource(R.string.backup_config),
                        summary = stringResource(R.string.backup_config_desc),
                        onClick = { backup.launchBackup(backup.backupFileName) },
                    )
                    MaterialActionItem(
                        icon = Icons.Outlined.Restore,
                        title = stringResource(R.string.restore_config),
                        summary = stringResource(R.string.restore_config_desc),
                        onClick = { backup.launchRestore() },
                    )
                    MaterialActionItem(
                        icon = Icons.Outlined.DeleteOutline,
                        title = stringResource(R.string.clear_config),
                        summary = stringResource(R.string.clear_config_desc),
                        onClick = { holder.requestClearConfig() },
                    )
                }
            }
        }
    }

    if (holder.showCiChannelConfirm) {
        AlertDialog(
            onDismissRequest = { holder.dismissCiChannelConfirm() },
            title = {
                Text(text = stringResource(R.string.update_channel_ci_warning_title))
            },
            text = {
                Text(text = stringResource(R.string.update_channel_ci_warning_message))
            },
            dismissButton = {
                TextButton(onClick = { holder.dismissCiChannelConfirm() }) {
                    Text(text = stringResource(R.string.cancel))
                }
            },
            confirmButton = {
                TextButton(
                    onClick = { holder.confirmCiChannel(context) },
                ) {
                    Text(text = stringResource(R.string.ok))
                }
            },
        )
    }

    if (holder.showClearConfigConfirm) {
        AlertDialog(
            onDismissRequest = { holder.dismissClearConfigConfirm() },
            title = {
                Text(text = stringResource(R.string.clear_config_confirm_title))
            },
            text = {
                Text(text = stringResource(R.string.clear_config_confirm_message))
            },
            dismissButton = {
                TextButton(onClick = { holder.dismissClearConfigConfirm() }) {
                    Text(text = stringResource(R.string.cancel))
                }
            },
            confirmButton = {
                TextButton(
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
