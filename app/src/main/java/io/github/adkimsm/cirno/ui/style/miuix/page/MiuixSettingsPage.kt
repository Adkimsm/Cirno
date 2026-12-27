@file:OptIn(ExperimentalScrollBarApi::class)
package io.github.adkimsm.cirno.ui.style.miuix.page

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.adkimsm.cirno.R
import io.github.adkimsm.cirno.ui.core.feature.NETWORK_SPEED_THRESHOLD_MAX
import io.github.adkimsm.cirno.ui.core.feature.NETWORK_SPEED_THRESHOLD_MIN
import io.github.adkimsm.cirno.ui.core.feature.formatSpeedThreshold
import io.github.adkimsm.cirno.ui.core.feature.rememberHookTypeIndex
import io.github.adkimsm.cirno.ui.core.feature.rememberSettingsBackupLaunchers
import io.github.adkimsm.cirno.ui.core.feature.rememberSettingsScreenState
import io.github.adkimsm.cirno.ui.core.feature.snapSpeedThreshold
import io.github.adkimsm.cirno.ui.core.navigation.LocalIsWideScreen
import io.github.adkimsm.cirno.ui.core.style.LocalUpdateAppState
import io.github.adkimsm.cirno.ui.core.utils.AnimatedExpand
import io.github.adkimsm.cirno.ui.core.utils.AppContext
import io.github.adkimsm.cirno.ui.core.utils.BackgroundManager
import io.github.adkimsm.cirno.ui.core.utils.UiPrefs
import io.github.adkimsm.cirno.ui.core.utils.WindowUtils
import io.github.adkimsm.cirno.ui.style.miuix.component.AdaptiveTopAppBar
import io.github.adkimsm.cirno.ui.style.miuix.component.BlurredBar
import io.github.adkimsm.cirno.ui.style.miuix.component.CirnoCard
import io.github.adkimsm.cirno.ui.style.miuix.component.LocalImageBackdrop
import io.github.adkimsm.cirno.ui.style.miuix.component.pageContentPadding
import io.github.adkimsm.cirno.ui.style.miuix.component.pageScrollModifiers
import io.github.adkimsm.cirno.ui.style.miuix.component.rememberBlurBackdrop
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.ScrollBehavior
import top.yukonga.miuix.kmp.basic.Slider
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.blur.LayerBackdrop
import top.yukonga.miuix.kmp.blur.isRenderEffectSupported
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.interfaces.ExperimentalScrollBarApi
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.OverlayDropdownPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
fun MiuixSettingsPage(
    active: Boolean,
    padding: PaddingValues,
    scrollEndHaptic: Boolean,
) {
    val isWideScreen = LocalIsWideScreen.current
    val imageBackdrop = LocalImageBackdrop.current
    val backdrop = if (imageBackdrop != null) null else rememberBlurBackdrop()
    val blurActive = imageBackdrop != null || backdrop != null
    val barColor = if (blurActive) Color.Transparent else MiuixTheme.colorScheme.surface
    val scrollBehavior = MiuixScrollBehavior()

    Scaffold(
        containerColor = Color.Transparent,
        topBar = {
            BlurredBar(backdrop, blurActive, scrollBehavior) {
                AdaptiveTopAppBar(
                    title = stringResource(R.string.settings),
                    isWideScreen = isWideScreen,
                    scrollBehavior = scrollBehavior,
                    color = barColor,
                )
            }
        },
    ) { innerPadding ->
        MiuixSettingsContent(
            active = active,
            padding = PaddingValues(
                top = innerPadding.calculateTopPadding(),
                bottom = padding.calculateBottomPadding(),
            ),
            topAppBarScrollBehavior = scrollBehavior,
            backdrop = backdrop,
            scrollEndHaptic = scrollEndHaptic,
        )
    }
}

@Composable
private fun MiuixSettingsContent(
    active: Boolean,
    padding: PaddingValues,
    topAppBarScrollBehavior: ScrollBehavior,
    backdrop: LayerBackdrop?,
    scrollEndHaptic: Boolean,
) {
    val context = LocalContext.current
    val isWideScreen = LocalIsWideScreen.current
    val updateAppState = LocalUpdateAppState.current
    val lazyListState = rememberLazyListState()
    val contentPadding = pageContentPadding(padding, padding, isWideScreen)
    val scope = rememberCoroutineScope()
    val screenState = rememberSettingsScreenState(WindowUtils::showToast)
    val holder = screenState.holder
    val lists = screenState.lists
    val backup = rememberSettingsBackupLaunchers(holder)
    val freezerModeFrozenUnavailableText = stringResource(R.string.freezer_mode_frozen_unavailable)
    val freezerModeUidUnavailableText = stringResource(R.string.freezer_mode_uid_unavailable)
    val batteryOptimizationUpdateFailedText = stringResource(R.string.battery_optimization_update_failed)
    val customBackgroundUpdatedText = stringResource(R.string.custom_background_updated)
    val customBackgroundUpdateFailedText = stringResource(R.string.custom_background_update_failed)
    val customBackgroundRemovedText = stringResource(R.string.custom_background_removed)
    val hookTypeErrorText = stringResource(R.string.error)
    val hookTypeRestartText = stringResource(R.string.hook_type_changed_restart)
    val clearConfigSuccessText = stringResource(R.string.clear_config_success)
    val clearConfigFailedText = stringResource(R.string.clear_config_failed)

    val backgroundLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val success = withContext(Dispatchers.IO) {
                BackgroundManager.set(context, uri)
            }
            AppContext.showToast(if (success) customBackgroundUpdatedText else customBackgroundUpdateFailedText)
        }
    }

    Box(modifier = if (backdrop != null) Modifier.layerBackdrop(backdrop) else Modifier) {
        LazyColumn(
            state = lazyListState,
            modifier = Modifier.pageScrollModifiers(scrollEndHaptic, true, topAppBarScrollBehavior),
            contentPadding = contentPadding,
        ) {
            if (active) {
                item {
                    SmallTitle(text = stringResource(R.string.settings_freeze_group))
                    CirnoCard(modifier = Modifier.padding(12.dp)) {
                        OverlayDropdownPreference(
                            title = stringResource(R.string.freezer_mode),
                            items = lists.freezerModeItems,
                            selectedIndex = holder.freezerModeIndex,
                            onSelectedIndexChange = {
                                holder.onFreezerModeSelected(
                                    scope,
                                    it,
                                    freezerModeFrozenUnavailableText,
                                    freezerModeUidUnavailableText,
                                )
                            },
                        )
                        OverlayDropdownPreference(
                            title = stringResource(R.string.battery_optimization_mode),
                            items = lists.batteryOptimizationModeItems,
                            selectedIndex = holder.batteryOptimizationModeIndex,
                            onSelectedIndexChange = {
                                holder.onBatteryOptimizationModeSelected(scope, it, batteryOptimizationUpdateFailedText)
                            },
                        )
                        Text(
                            text = stringResource(R.string.interval_freeze_delay) + " | " + holder.freezeDelay.toInt() + " s",
                            modifier = Modifier.padding(17.dp),
                        )
                        Slider(
                            value = holder.freezeDelay,
                            onValueChange = { holder.freezeDelay = it },
                            onValueChangeFinished = { holder.commitFreezeDelay() },
                            valueRange = 1f..30f,
                            steps = 28,
                            modifier = Modifier.padding(horizontal = 12.dp).padding(bottom = 12.dp),
                        )
                        Text(
                            text = stringResource(R.string.wake_freeze_delay) + " | " + holder.wakeFreezeDelay.toInt() + " s",
                            modifier = Modifier.padding(17.dp),
                        )
                        Slider(
                            value = holder.wakeFreezeDelay,
                            onValueChange = { holder.wakeFreezeDelay = it },
                            onValueChangeFinished = { holder.commitWakeFreezeDelay() },
                            valueRange = 1f..120f,
                            steps = 118,
                            modifier = Modifier.padding(horizontal = 12.dp).padding(bottom = 12.dp),
                        )
                        Text(
                            text = stringResource(R.string.network_speed_threshold) + " | " + formatSpeedThreshold(holder.networkSpeedThreshold.toInt()),
                            modifier = Modifier.padding(17.dp),
                        )
                        Slider(
                            value = holder.networkSpeedThreshold,
                            onValueChange = { holder.networkSpeedThreshold = snapSpeedThreshold(it) },
                            onValueChangeFinished = { holder.commitNetworkSpeedThreshold() },
                            valueRange = NETWORK_SPEED_THRESHOLD_MIN.toFloat()..NETWORK_SPEED_THRESHOLD_MAX.toFloat(),
                            steps = 0,
                            modifier = Modifier.padding(horizontal = 12.dp).padding(bottom = 12.dp),
                        )
                        val hookTypeItems = holder.hookTypeItems()
                        val hookTypeIndex = rememberHookTypeIndex(holder, hookTypeItems)
                        OverlayDropdownPreference(
                            title = stringResource(R.string.hook_type),
                            items = hookTypeItems,
                            selectedIndex = hookTypeIndex.intValue,
                            onSelectedIndexChange = {
                                holder.onHookTypeSelected(
                                    hookTypeItems,
                                    it,
                                    hookTypeIndex,
                                    hookTypeErrorText,
                                    hookTypeRestartText,
                                )
                            },
                        )
                    }
                }

                item {
                    SmallTitle(text = stringResource(R.string.settings_ui_group))
                    CirnoCard(modifier = Modifier.padding(12.dp)) {
                        OverlayDropdownPreference(
                            title = stringResource(R.string.ui_style),
                            items = lists.uiStyleItems,
                            selectedIndex = holder.uiStyleIndex,
                            onSelectedIndexChange = {
                                holder.onUiStyleSelected(context, it, updateAppState)
                            },
                        )

                        OverlayDropdownPreference(
                            title = stringResource(R.string.update_channel),
                            items = lists.updateChannelItems,
                            selectedIndex = holder.updateChannelIndex,
                            onSelectedIndexChange = {
                                holder.onUpdateChannelSelected(context, it)
                            },
                        )

                        OverlayDropdownPreference(
                            title = stringResource(R.string.navigation_style),
                            items = lists.navItems,
                            selectedIndex = holder.navIndex,
                            onSelectedIndexChange = {
                                holder.navIndex = it
                                UiPrefs.setNavigationStyle(context, it)
                                updateAppState { state -> state.copy(navigationStyle = it) }
                            },
                        )

                        OverlayDropdownPreference(
                            title = stringResource(R.string.theme_mode),
                            items = lists.themeItems,
                            selectedIndex = holder.themeIndex,
                            onSelectedIndexChange = {
                                holder.themeIndex = it
                                UiPrefs.setColorMode(context, it)
                                updateAppState { state -> state.copy(colorMode = it) }
                            },
                        )

                        AnimatedExpand(visible = holder.themeIndex in 3..5) {
                            Column {
                                OverlayDropdownPreference(
                                    title = stringResource(R.string.theme_key_color),
                                    items = lists.keyColorItems,
                                    selectedIndex = holder.keyColorIndex,
                                    onSelectedIndexChange = {
                                        holder.keyColorIndex = it
                                        UiPrefs.setThemeKeyColor(context, it)
                                        updateAppState { state -> state.copy(themeKeyColor = it) }
                                    },
                                )

                                OverlayDropdownPreference(
                                    title = stringResource(R.string.theme_color_spec),
                                    items = lists.colorSpecItems,
                                    selectedIndex = holder.colorSpecIndex,
                                    onSelectedIndexChange = {
                                        holder.colorSpecIndex = it
                                        UiPrefs.setThemeColorSpec(context, it)
                                        updateAppState { state -> state.copy(themeColorSpec = it) }
                                    },
                                )

                                OverlayDropdownPreference(
                                    title = stringResource(R.string.theme_palette_style),
                                    items = lists.paletteStyleItems,
                                    selectedIndex = holder.paletteStyleIndex,
                                    onSelectedIndexChange = {
                                        holder.paletteStyleIndex = it
                                        UiPrefs.setThemePaletteStyle(context, it)
                                        updateAppState { state -> state.copy(themePaletteStyle = it) }
                                    },
                                )
                            }
                        }

                        if (isRenderEffectSupported()) {
                            SwitchPreference(
                                title = stringResource(R.string.blur_ui),
                                summary = stringResource(R.string.blur_ui_desc),
                                checked = holder.blurEnabled == 1,
                                onCheckedChange = {
                                    holder.blurEnabled = if (it) 1 else 0
                                    UiPrefs.setBlur(context, it)
                                    updateAppState { state -> state.copy(blur = it) }
                                },
                            )
                        }

                        ArrowPreference(
                            title = stringResource(R.string.custom_background),
                            summary = stringResource(R.string.custom_background_desc),
                            onClick = { backgroundLauncher.launch(arrayOf("image/*")) },
                        )

                        if (BackgroundManager.currentUri != null) {
                            ArrowPreference(
                                title = stringResource(R.string.remove_custom_background),
                                onClick = {
                                    BackgroundManager.remove(context)
                                    AppContext.showToast(customBackgroundRemovedText)
                                },
                            )
                        }
                    }
                }

                item {
                    SmallTitle(text = stringResource(R.string.settings_log_group))
                    CirnoCard(modifier = Modifier.padding(12.dp)) {
                        OverlayDropdownPreference(
                            title = stringResource(R.string.log_level),
                            items = lists.levelItems,
                            selectedIndex = holder.levelIndex,
                            onSelectedIndexChange = { holder.onLogLevelSelected(it) },
                        )
                    }
                }

                item {
                    SmallTitle(text = stringResource(R.string.settings_backup_group))
                    CirnoCard(modifier = Modifier.padding(12.dp)) {
                        ArrowPreference(
                            title = stringResource(R.string.backup_config),
                            summary = stringResource(R.string.backup_config_desc),
                            onClick = { backup.launchBackup(backup.backupFileName) },
                        )

                        ArrowPreference(
                            title = stringResource(R.string.restore_config),
                            summary = stringResource(R.string.restore_config_desc),
                            onClick = { backup.launchRestore() },
                        )

                        ArrowPreference(
                            title = stringResource(R.string.clear_config),
                            summary = stringResource(R.string.clear_config_desc),
                            onClick = { holder.requestClearConfig() },
                        )
                    }
                }
            }
        }

        OverlayDialog(
            title = stringResource(R.string.update_channel_ci_warning_title),
            summary = stringResource(R.string.update_channel_ci_warning_message),
            show = holder.showCiChannelConfirm,
            onDismissRequest = { holder.dismissCiChannelConfirm() },
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TextButton(
                    modifier = Modifier.weight(1f),
                    text = stringResource(R.string.cancel),
                    onClick = { holder.dismissCiChannelConfirm() },
                )
                TextButton(
                    modifier = Modifier.weight(1f),
                    text = stringResource(R.string.ok),
                    colors = ButtonDefaults.textButtonColorsPrimary(),
                    onClick = { holder.confirmCiChannel(context) },
                )
            }
        }

        OverlayDialog(
            title = stringResource(R.string.clear_config_confirm_title),
            summary = stringResource(R.string.clear_config_confirm_message),
            show = holder.showClearConfigConfirm,
            onDismissRequest = { holder.dismissClearConfigConfirm() },
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TextButton(
                    modifier = Modifier.weight(1f),
                    text = stringResource(R.string.cancel),
                    onClick = { holder.dismissClearConfigConfirm() },
                )
                TextButton(
                    modifier = Modifier.weight(1f),
                    text = stringResource(R.string.ok),
                    colors = ButtonDefaults.textButtonColorsPrimary(),
                    onClick = {
                        holder.confirmClearConfig(
                            context = context,
                            successText = clearConfigSuccessText,
                            failedText = clearConfigFailedText,
                        )
                    },
                )
            }
        }
    }
}
