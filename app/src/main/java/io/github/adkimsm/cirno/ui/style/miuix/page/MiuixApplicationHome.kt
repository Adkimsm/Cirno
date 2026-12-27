@file:OptIn(ExperimentalScrollBarApi::class)
package io.github.adkimsm.cirno.ui.style.miuix.page

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.adkimsm.cirno.R
import io.github.adkimsm.cirno.configs.checkers.AppConfigs
import io.github.adkimsm.cirno.ui.core.feature.AppConfigOomAdjDialogHost
import io.github.adkimsm.cirno.ui.core.feature.AppConfigTarget
import io.github.adkimsm.cirno.ui.core.feature.backgroundOomAdjItems
import io.github.adkimsm.cirno.ui.core.feature.backgroundOomAdjSelectedIndex
import io.github.adkimsm.cirno.ui.core.feature.rememberAppConfigState
import io.github.adkimsm.cirno.ui.core.utils.AnimatedExpand
import io.github.adkimsm.cirno.ui.core.utils.BackgroundManager
import io.github.adkimsm.cirno.ui.core.utils.UiPrefs
import io.github.adkimsm.cirno.ui.core.utils.WindowUtils
import io.github.adkimsm.cirno.ui.core.utils.shouldShowSplitPane
import io.github.adkimsm.cirno.ui.style.miuix.component.AdaptiveTopAppBar
import io.github.adkimsm.cirno.ui.style.miuix.component.BackNavigationIcon
import io.github.adkimsm.cirno.ui.style.miuix.component.BlurredBar
import io.github.adkimsm.cirno.ui.style.miuix.component.CirnoCard
import io.github.adkimsm.cirno.ui.style.miuix.component.LocalImageBackdrop
import io.github.adkimsm.cirno.ui.style.miuix.component.MiuixBackground
import io.github.adkimsm.cirno.ui.style.miuix.component.pageContentPadding
import io.github.adkimsm.cirno.ui.style.miuix.component.pageScrollModifiers
import io.github.adkimsm.cirno.ui.style.miuix.component.rememberBlurBackdrop
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.InputField
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SearchBar
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.blur.isRenderEffectSupported
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.basic.Search
import top.yukonga.miuix.kmp.interfaces.ExperimentalScrollBarApi
import top.yukonga.miuix.kmp.preference.OverlayDropdownPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme.colorScheme

@Composable
fun MiuixApplicationHome(
    target: AppConfigTarget,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val scrollBehavior = MiuixScrollBehavior()
    val isWideScreen = shouldShowSplitPane()
    val holder = rememberAppConfigState(target, WindowUtils::showToast)
    val builtinWhitelistSummary = stringResource(R.string.builtin_whitelist_summary)
    val whitelistExemptionBlocked = stringResource(R.string.whitelist_exemption_blocked)
    var processQuery by rememberSaveable { mutableStateOf("") }
    var processSearchExpanded by rememberSaveable { mutableStateOf(false) }
    val processBehaviors = context.resources.getStringArray(R.array.process_behaviors).toList()
    val backgroundOomAdjUpdateFailed = stringResource(R.string.background_oom_level_update_failed)
    val batteryOptimizationUpdateFailedText = stringResource(R.string.battery_optimization_update_failed)

    AppConfigOomAdjDialogHost(holder)

    val blurUiEnabled = UiPrefs.getBlur(context)
    val backdrop = rememberBlurBackdrop(blurUiEnabled, true)
    val imageBackdrop = if (blurUiEnabled && BackgroundManager.currentUri != null && isRenderEffectSupported()) {
        rememberLayerBackdrop { drawContent() }
    } else null
    val blurActive = imageBackdrop != null || backdrop != null
    val barColor = if (blurActive) Color.Transparent else colorScheme.surface

    CompositionLocalProvider(LocalImageBackdrop provides imageBackdrop) {
        Scaffold(
            containerColor = Color.Transparent,
            topBar = {
                BlurredBar(backdrop, blurActive, scrollBehavior) {
                    AdaptiveTopAppBar(
                        title = target.appName,
                        isWideScreen = isWideScreen,
                        scrollBehavior = scrollBehavior,
                        color = barColor,
                        navigationIcon = { BackNavigationIcon(onClick = onBack) },
                    )
                }
            },
        ) { padding ->
            val lazyListState = rememberLazyListState()
            val contentPadding = pageContentPadding(padding, padding, isWideScreen)
            MiuixBackground(imageBackdrop = imageBackdrop) {
                Box(modifier = if (backdrop != null) Modifier.layerBackdrop(backdrop) else Modifier) {
                    LazyColumn(
                        state = lazyListState,
                        modifier = Modifier.pageScrollModifiers(true, true, scrollBehavior),
                        contentPadding = contentPadding,
                    ) {
                        item {
                            CirnoCard(modifier = Modifier.padding(12.dp)) {
                                if (holder.isSystemApp == false) {
                                    SwitchPreference(
                                        title = stringResource(R.string.white_app),
                                        summary = if (holder.isBuiltinWhitelistApp) builtinWhitelistSummary else null,
                                        checked = holder.isBuiltinWhitelistApp || holder.white,
                                        enabled = !holder.isBuiltinWhitelistApp && !holder.whitelistOrOngoingNotificationUpdating,
                                        onCheckedChange = { holder.onWhiteChanged(it) },
                                    )
                                }

                                if (holder.isSystemApp == false && holder.batteryOptimizationTakeoverEnabled) {
                                    SwitchPreference(
                                        title = stringResource(R.string.battery_opt),
                                        summary = if (holder.batteryOptimizationDiffers) {
                                            stringResource(R.string.battery_optimization_shared_state)
                                        } else null,
                                        checked = holder.batteryOptimizationEnabled,
                                        enabled = !holder.batteryOptimizationUnknown && !holder.batteryOptimizationUpdating,
                                        onCheckedChange = {
                                            holder.onBatteryOptimizationChanged(it, batteryOptimizationUpdateFailedText)
                                        },
                                    )
                                }

                                AnimatedExpand(visible = holder.showExemptions) {
                                    Column {
                                        SwitchPreference(
                                            title = stringResource(R.string.background_play),
                                            checked = holder.backgroundPlay,
                                            enabled = !holder.userWhitelist,
                                            onCheckedChange = {
                                                holder.onBackgroundPlayChanged(it, whitelistExemptionBlocked)
                                            },
                                        )

                                        SwitchPreference(
                                            title = stringResource(R.string.location_check),
                                            checked = holder.locationUse,
                                            enabled = !holder.userWhitelist,
                                            onCheckedChange = {
                                                holder.onLocationUseChanged(it, whitelistExemptionBlocked)
                                            },
                                        )

                                        SwitchPreference(
                                            title = stringResource(R.string.netreceive_unfreeze),
                                            summary = if (holder.packetAvailable == true) null else stringResource(R.string.packet_required_summary),
                                            checked = holder.networkMessage,
                                            enabled = holder.packetAvailable == true && !holder.userWhitelist,
                                            onCheckedChange = {
                                                holder.onNetworkMessageChanged(it, whitelistExemptionBlocked)
                                            },
                                        )

                                        SwitchPreference(
                                            title = stringResource(R.string.network_speed_check),
                                            checked = holder.networkSpeed,
                                            enabled = !holder.userWhitelist,
                                            onCheckedChange = {
                                                holder.onNetworkSpeedChanged(it, whitelistExemptionBlocked)
                                            },
                                        )

                                        val ongoingNotificationError = stringResource(R.string.ongoing_notification_update_failed)
                                        SwitchPreference(
                                            title = stringResource(R.string.ongoing_notification),
                                            checked = holder.ongoingNotification,
                                            enabled = !holder.userWhitelist && !holder.whitelistOrOngoingNotificationUpdating,
                                            onCheckedChange = { holder.onOngoingNotificationChanged(it, ongoingNotificationError) },
                                        )
                                    }
                                }

                                SwitchPreference(
                                    title = stringResource(R.string.block_autostart),
                                    checked = holder.blockAutostart,
                                    enabled = !holder.userWhitelist,
                                    onCheckedChange = {
                                        holder.onBlockAutostartChanged(it, whitelistExemptionBlocked)
                                    },
                                )

                                OverlayDropdownPreference(
                                    title = stringResource(R.string.background_oom_level),
                                    items = backgroundOomAdjItems(holder.backgroundOomAdj),
                                    selectedIndex = backgroundOomAdjSelectedIndex(holder.backgroundOomAdj),
                                    onSelectedIndexChange = {
                                        holder.onBackgroundOomAdjPresetSelected(it, backgroundOomAdjUpdateFailed)
                                    },
                                )

                                SwitchPreference(
                                    title = stringResource(R.string.black_app),
                                    summary = if (holder.isBuiltinWhitelistApp) stringResource(R.string.builtin_whitelist_blacklist_blocked) else null,
                                    checked = holder.black,
                                    onCheckedChange = { holder.onBlackChanged(it) },
                                )
                            }
                        }

                        if (holder.showProcessControl) {
                            item {
                                Column(modifier = Modifier.animateItem()) {
                                    SmallTitle(text = stringResource(R.string.process_freeze_control))
                                    CirnoCard(modifier = Modifier.padding(12.dp)) {
                                        if (holder.processList.isEmpty()) {
                                            Box(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(16.dp),
                                                contentAlignment = Alignment.Center,
                                            ) {
                                                Text(
                                                    text = stringResource(R.string.no_process_hint),
                                                    color = Color.Gray,
                                                )
                                            }
                                        } else {
                                            val keyboardController = LocalSoftwareKeyboardController.current
                                            SearchBar(
                                                inputField = {
                                                    InputField(
                                                        query = processQuery,
                                                        onQueryChange = { processQuery = it },
                                                        onSearch = { keyboardController?.hide() },
                                                        expanded = processSearchExpanded,
                                                        onExpandedChange = { processSearchExpanded = it },
                                                        label = stringResource(R.string.search),
                                                        leadingIcon = {
                                                            Icon(
                                                                imageVector = MiuixIcons.Basic.Search,
                                                                contentDescription = null,
                                                                modifier = Modifier
                                                                    .padding(start = 12.dp, end = 8.dp)
                                                                    .size(20.dp)
                                                                    .alpha(0.4f),
                                                                tint = colorScheme.onSurfaceContainer,
                                                            )
                                                        },
                                                    )
                                                },
                                                expanded = processSearchExpanded,
                                                onExpandedChange = { processSearchExpanded = it },
                                                modifier = Modifier.padding(start = 12.dp, end = 12.dp, top = 12.dp),
                                            ) {}

                                            val query = processQuery.trim()
                                            val visibleProcesses = if (query.isEmpty()) {
                                                holder.processList
                                            } else {
                                                holder.processList.filter { it.contains(query, ignoreCase = true) }
                                            }

                                            if (visibleProcesses.isEmpty()) {
                                                Box(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .padding(16.dp),
                                                    contentAlignment = Alignment.Center,
                                                ) {
                                                    Text(
                                                        text = stringResource(R.string.no_process_hint),
                                                        color = Color.Gray,
                                                    )
                                                }
                                            } else {
                                                visibleProcesses.forEach { processName ->
                                                    val behavior = remember(processName) {
                                                        mutableStateOf(
                                                            AppConfigs.getProcessBehavior(
                                                                target.packageName,
                                                                target.userId,
                                                                processName,
                                                            )
                                                        )
                                                    }
                                                    OverlayDropdownPreference(
                                                        title = processName,
                                                        items = processBehaviors,
                                                        selectedIndex = behavior.value,
                                                        onSelectedIndexChange = { selected ->
                                                            holder.setProcessBehavior(processName, selected, behavior)
                                                        },
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
