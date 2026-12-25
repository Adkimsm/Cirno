package io.github.adkimsm.cirno.ui.page.material

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.DoNotDisturbOn
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.NetworkCheck
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material.icons.rounded.WifiTethering
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.adkimsm.cirno.ApplicationActivity
import io.github.adkimsm.cirno.R
import io.github.adkimsm.cirno.configs.checkers.AppConfigs
import io.github.adkimsm.cirno.ui.page.AppConfigOomAdjDialogHost
import io.github.adkimsm.cirno.ui.page.backgroundOomAdjItems
import io.github.adkimsm.cirno.ui.page.backgroundOomAdjSelectedIndex
import io.github.adkimsm.cirno.ui.page.rememberAppConfigState
import io.github.adkimsm.cirno.ui.utils.AnimatedExpand
import io.github.adkimsm.cirno.ui.utils.shouldShowSplitPane

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MaterialApplicationHome(activity: ApplicationActivity) {
    val isWideScreen = shouldShowSplitPane()
    val appName = activity.intent.getStringExtra("appName") ?: "App"
    val packageName = activity.intent.getStringExtra("packageName") ?: return
    val userId = activity.intent.getStringExtra("userId")?.toIntOrNull() ?: 0
    val systemApp = activity.intent.takeIf { it.hasExtra("isSystemApp") }?.getBooleanExtra("isSystemApp", false)
    val holder = rememberAppConfigState(packageName, userId, systemApp)
    val builtinWhitelistSummary = stringResource(R.string.builtin_whitelist_summary)
    val whitelistExemptionBlocked = stringResource(R.string.whitelist_exemption_blocked)
    var processQuery by rememberSaveable { mutableStateOf("") }
    val processBehaviors = stringArrayResource(R.array.process_behaviors)
    val backgroundOomAdjUpdateFailed = stringResource(R.string.background_oom_level_update_failed)
    val batteryOptimizationUpdateFailedText = stringResource(R.string.battery_optimization_update_failed)

    val appInfoTitle = stringResource(R.string.app_info)
    val whiteAppTitle = stringResource(R.string.white_app)
    val batteryOptTitle = stringResource(R.string.battery_opt)
    val batteryOptSharedSummary = stringResource(R.string.battery_optimization_shared_state)
    val blockAutostartTitle = stringResource(R.string.block_autostart)
    val backgroundOomTitle = stringResource(R.string.background_oom_level)
    val backgroundOomOptions = backgroundOomAdjItems(holder.backgroundOomAdj)
    val blackAppTitle = stringResource(R.string.black_app)
    val builtinWhitelistBlacklistSummary = stringResource(R.string.builtin_whitelist_blacklist_blocked)

    val otherConfigTitle = stringResource(R.string.other_config)
    val backgroundPlayTitle = stringResource(R.string.background_play)
    val locationCheckTitle = stringResource(R.string.location_check)
    val netReceiveTitle = stringResource(R.string.netreceive_unfreeze)
    val packetRequiredSummary = stringResource(R.string.packet_required_summary)
    val networkSpeedCheckTitle = stringResource(R.string.network_speed_check)
    val ongoingNotificationTitle = stringResource(R.string.ongoing_notification)
    val ongoingNotificationError = stringResource(R.string.ongoing_notification_update_failed)

    val processFreezeControlTitle = stringResource(R.string.process_freeze_control)
    val noProcessHint = stringResource(R.string.no_process_hint)

    AppConfigOomAdjDialogHost(holder)

    MaterialPageScaffold(
        title = appName,
        subtitle = packageName + if (userId != 0) "#$userId" else "",
        padding = PaddingValues(bottom = if (isWideScreen) 0.dp else 16.dp),
        navigationIcon = {
            IconButton(onClick = { activity.finish() }) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = stringResource(R.string.back),
                )
            }
        },
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item(key = "basic_policy") {
            MaterialSettingsSection(title = appInfoTitle) {
                if (holder.isSystemApp == false) {
                    MaterialSwitchItem(
                        icon = Icons.Rounded.VerifiedUser,
                        title = whiteAppTitle,
                        summary = if (holder.isBuiltinWhitelistApp) builtinWhitelistSummary else null,
                        checked = holder.isBuiltinWhitelistApp || holder.white,
                        enabled = !holder.isBuiltinWhitelistApp && !holder.whitelistOrOngoingNotificationUpdating,
                    ) {
                        holder.onWhiteChanged(it)
                    }
                }

                if (holder.isSystemApp == false && holder.batteryOptimizationTakeoverEnabled) {
                    MaterialSwitchItem(
                        icon = Icons.Rounded.BatteryChargingFull,
                        title = batteryOptTitle,
                        summary = if (holder.batteryOptimizationDiffers) batteryOptSharedSummary else null,
                        checked = holder.batteryOptimizationEnabled,
                        enabled = !holder.batteryOptimizationUnknown && !holder.batteryOptimizationUpdating,
                    ) {
                        holder.onBatteryOptimizationChanged(it, batteryOptimizationUpdateFailedText)
                    }
                }

                MaterialSwitchItem(
                    icon = Icons.Rounded.DoNotDisturbOn,
                    title = blockAutostartTitle,
                    summary = null,
                    checked = holder.blockAutostart,
                    enabled = !holder.userWhitelist,
                ) {
                    holder.onBlockAutostartChanged(it, whitelistExemptionBlocked)
                }

                MaterialDropdownItem(
                    icon = Icons.Rounded.Layers,
                    title = backgroundOomTitle,
                    items = backgroundOomOptions,
                    selectedIndex = backgroundOomAdjSelectedIndex(holder.backgroundOomAdj),
                ) { index ->
                    holder.onBackgroundOomAdjPresetSelected(index, backgroundOomAdjUpdateFailed)
                }

                MaterialSwitchItem(
                    icon = Icons.Rounded.Block,
                    title = blackAppTitle,
                    summary = if (holder.isBuiltinWhitelistApp) builtinWhitelistBlacklistSummary else null,
                    checked = holder.black,
                ) {
                    holder.onBlackChanged(it)
                }
            }
        }

        item(key = "exemptions") {
            AnimatedExpand(
                visible = (!holder.isBuiltinWhitelistApp && holder.isSystemApp == false) || holder.black,
            ) {
                MaterialSettingsSection(title = otherConfigTitle) {
                    MaterialSwitchItem(
                        icon = Icons.Rounded.MusicNote,
                        title = backgroundPlayTitle,
                        summary = null,
                        checked = holder.backgroundPlay,
                        enabled = !holder.userWhitelist,
                    ) {
                        holder.onBackgroundPlayChanged(it, whitelistExemptionBlocked)
                    }
                    MaterialSwitchItem(
                        icon = Icons.Rounded.LocationOn,
                        title = locationCheckTitle,
                        summary = null,
                        checked = holder.locationUse,
                        enabled = !holder.userWhitelist,
                    ) {
                        holder.onLocationUseChanged(it, whitelistExemptionBlocked)
                    }
                    MaterialSwitchItem(
                        icon = Icons.Rounded.WifiTethering,
                        title = netReceiveTitle,
                        summary = if (holder.packetAvailable == true) null else packetRequiredSummary,
                        checked = holder.networkMessage,
                        enabled = holder.packetAvailable == true && !holder.userWhitelist,
                    ) {
                        holder.onNetworkMessageChanged(it, whitelistExemptionBlocked)
                    }
                    MaterialSwitchItem(
                        icon = Icons.Rounded.NetworkCheck,
                        title = networkSpeedCheckTitle,
                        summary = null,
                        checked = holder.networkSpeed,
                        enabled = !holder.userWhitelist,
                    ) {
                        holder.onNetworkSpeedChanged(it, whitelistExemptionBlocked)
                    }
                    MaterialSwitchItem(
                        icon = Icons.Rounded.NotificationsActive,
                        title = ongoingNotificationTitle,
                        summary = null,
                        checked = holder.ongoingNotification,
                        enabled = !holder.userWhitelist && !holder.whitelistOrOngoingNotificationUpdating,
                    ) {
                        holder.onOngoingNotificationChanged(it, ongoingNotificationError)
                    }
                }
            }
        }

        if (holder.processListLoaded && !holder.userWhitelist &&
            (holder.isBuiltinWhitelistApp || holder.isSystemApp != null) &&
            (holder.isSystemApp == true || holder.isBuiltinWhitelistApp) == holder.black
        ) {
            item(key = "process_control") {
                Column(modifier = Modifier.animateItem()) {
                    MaterialSectionHeader(title = processFreezeControlTitle)
                    if (holder.processList.isEmpty()) {
                        MaterialSurfaceCard(
                            contentPadding = PaddingValues(20.dp),
                        ) {
                            Box(
                                modifier = Modifier.fillMaxWidth(),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = noProcessHint,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    } else {
                        MaterialPillSearchBar(
                            query = processQuery,
                            onQueryChange = { processQuery = it },
                        )
                        Spacer(modifier = Modifier.height(10.dp))

                        val query = processQuery.trim()
                        val visibleProcesses = if (query.isEmpty()) {
                            holder.processList
                        } else {
                            holder.processList.filter { it.contains(query, ignoreCase = true) }
                        }

                        if (visibleProcesses.isEmpty()) {
                            MaterialSurfaceCard(
                                contentPadding = PaddingValues(20.dp),
                            ) {
                                Box(
                                    modifier = Modifier.fillMaxWidth(),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = noProcessHint,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        } else {
                            val behaviors = remember(processBehaviors) { processBehaviors.toList() }
                            MaterialSettingsSection {
                                visibleProcesses.forEach { processName ->
                                    item { index, count ->
                                        val behavior = remember(processName) {
                                            mutableStateOf(AppConfigs.getProcessBehavior(packageName, userId, processName))
                                        }
                                        ProcessBehaviorDropdownRow(
                                            processName = processName,
                                            behaviors = behaviors,
                                            selectedIndex = behavior.value,
                                            index = index,
                                            count = count,
                                            onSelect = { selected ->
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

@Composable
private fun ProcessBehaviorDropdownRow(
    processName: String,
    behaviors: List<String>,
    selectedIndex: Int,
    index: Int,
    count: Int,
    onSelect: (Int) -> Unit,
) {
    // Reuse the standard segmented dropdown row rendering directly for dynamic per-process state.
    val scope = remember(processName, behaviors, selectedIndex) {
        MaterialSegmentedScope().apply {
            MaterialDropdownItem(
                icon = Icons.Rounded.Memory,
                title = processName,
                items = behaviors,
                selectedIndex = selectedIndex,
                onSelectedIndexChange = onSelect,
            )
        }
    }
    scope.items.firstOrNull()?.invoke(index, count)
}
