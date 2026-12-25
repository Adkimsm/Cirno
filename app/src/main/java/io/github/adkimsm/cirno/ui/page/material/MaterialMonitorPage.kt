package io.github.adkimsm.cirno.ui.page.material

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.rounded.AcUnit
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.PriorityHigh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.DropdownMenuGroup
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.DropdownMenuPopup
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalIconToggleButton
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorPosition
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.google.accompanist.drawablepainter.rememberDrawablePainter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import io.github.adkimsm.cirno.R
import io.github.adkimsm.cirno.configs.policy.FreezeExemption
import io.github.adkimsm.cirno.entity.AppItem
import io.github.adkimsm.cirno.provide.ApplicationBinder
import io.github.adkimsm.cirno.ui.dialog.MaterialRunningProcessDialog
import io.github.adkimsm.cirno.ui.utils.AppContext
import io.github.adkimsm.cirno.ui.viewModel.MonitorViewModel
import java.math.BigDecimal
import java.math.RoundingMode
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun MaterialMonitorPage(
    viewModel: MonitorViewModel,
    padding: PaddingValues,
) {
    val apps by viewModel.cacheFilterApps.collectAsStateWithLifecycle()
    val searchValue by viewModel.search.collectAsStateWithLifecycle()
    val updatedApps by viewModel.updatedApps.collectAsStateWithLifecycle()
    val filterApps by viewModel.filterApps.collectAsStateWithLifecycle()
    val hasLoadedOnce by viewModel.hasLoadedOnce.collectAsStateWithLifecycle()
    val lifecycleOwner = LocalLifecycleOwner.current
    val isActive = remember { mutableStateOf(false) }
    var searchExpanded by rememberSaveable { mutableStateOf(false) }
    var sortAscending by rememberSaveable { mutableStateOf(true) }
    var isRefreshing by remember { mutableStateOf(false) }
    var processDialogTarget by remember { mutableStateOf<AppItem?>(null) }

    LaunchedEffect(isRefreshing) {
        if (!isRefreshing) return@LaunchedEffect
        viewModel.getMonitorApps(showLoading = false)
        isRefreshing = false
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_START) {
                isActive.value = true
            } else if (event == Lifecycle.Event.ON_STOP) {
                isActive.value = false
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(isActive.value) {
        viewModel.getMonitorApps()
        while (isActive.value) {
            delay(1500)
            viewModel.getMonitorApps(showLoading = false)
        }
    }

    val sortedApps = remember(apps, sortAscending) {
        sortMonitorApps(apps, sortAscending)
    }

    MaterialPageScaffold(
        title = stringResource(R.string.running_list),
        padding = padding,
        isRefreshing = isRefreshing,
        onRefresh = { isRefreshing = true },
        verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap),
        actions = {
            FilledTonalIconToggleButton(
                checked = searchExpanded,
                onCheckedChange = { searchExpanded = it },
            ) {
                Icon(
                    imageVector = Icons.Rounded.Search,
                    contentDescription = stringResource(R.string.search),
                )
            }
            FilledTonalIconToggleButton(
                checked = !sortAscending,
                onCheckedChange = { sortAscending = !it },
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.Sort,
                    contentDescription = stringResource(R.string.sort),
                )
            }
        },
        header = {
            AnimatedVisibility(
                visible = searchExpanded,
                enter = expandVertically(MaterialTheme.motionScheme.defaultSpatialSpec()) +
                    fadeIn(MaterialTheme.motionScheme.fastEffectsSpec()),
                exit = shrinkVertically(MaterialTheme.motionScheme.fastSpatialSpec()) +
                    fadeOut(MaterialTheme.motionScheme.fastEffectsSpec()),
            ) {
                MaterialPillSearchBar(
                    query = searchValue,
                    onQueryChange = { viewModel.updateSearch(it) },
                    modifier = Modifier.padding(bottom = 10.dp),
                )
            }
        },
    ) {
        if (!updatedApps) {
            item(key = "loading") {
                MaterialLoadingIndicator(
                    modifier = Modifier.fillMaxWidth().padding(top = 96.dp),
                )
            }
        } else if (hasLoadedOnce && filterApps.isEmpty()) {
            item(key = "empty") {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(top = 88.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Memory,
                        contentDescription = null,
                        modifier = Modifier.size(40.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = stringResource(R.string.monitor_empty),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        } else {
            val count = sortedApps.size
            itemsIndexed(
                items = sortedApps,
                key = { _, it -> it.packageName + "#" + it.userId },
            ) { index, app ->
                MaterialMonitorListItem(
                    app = app,
                    index = index,
                    count = count,
                    onViewProcesses = { processDialogTarget = app },
                )
            }
        }
    }

    processDialogTarget?.let { target ->
        MaterialRunningProcessDialog(
            app = target,
            onDismissRequest = { processDialogTarget = null },
        )
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun MaterialMonitorListItem(
    app: AppItem,
    index: Int,
    count: Int,
    onViewProcesses: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val systemNotFlaggedText = stringResource(R.string.system_not_flagged_but_frozen)
    val networkSpeedFailedText = stringResource(R.string.network_speed_failed)
    val frozenText = "${app.frozenType} ${stringResource(R.string.freezing)}"
    val processSuffix = stringResource(R.string.process)
    val frozenSuffix = stringResource(R.string.is_frozen)
    val frozenWrongText = stringResource(R.string.frozen_wrong)
    val itemBgColor = materialItemContainerColor()
    val hasFreezeError = app.frozenType == "SYSTEM_NOT_FLAGGED_BUT_FROZEN"
    val hasFrozenProcesses = app.frozenProcessCount > 0
    val isActiveCpu = app.cpuUsage > 0.05
    var menuExpanded by remember { mutableStateOf(false) }

    val subtitleText = buildAnnotatedString {
        append("${app.applicationProcessCount}$processSuffix")
        if (hasFrozenProcesses) {
            append(" · ${app.frozenProcessCount}$frozenSuffix")
            append(" · ")
            withStyle(
                SpanStyle(
                    color = MaterialTheme.colorScheme.tertiary,
                    fontWeight = FontWeight.SemiBold,
                ),
            ) {
                append("V2")
            }
        }
        if (hasFreezeError) {
            append(" · ")
            withStyle(
                SpanStyle(
                    color = MaterialTheme.colorScheme.error,
                    fontWeight = FontWeight.SemiBold,
                ),
            ) {
                append(frozenWrongText)
            }
        }
    }

    Box(modifier = Modifier.fillMaxWidth()) {
        SegmentedListItem(
            onClick = {
                when {
                    app.networkSpeedEnabled -> {
                        scope.launch {
                            val speedText = withContext(Dispatchers.IO) { getNetworkSpeedText(app) }
                            AppContext.showToast(speedText ?: networkSpeedFailedText)
                        }
                    }
                    hasFreezeError -> AppContext.showToast(systemNotFlaggedText)
                    !app.isFrozen -> AppContext.showToast(FreezeExemption.fromReason(app.notFrozenReason).displayText)
                    else -> AppContext.showToast(frozenText)
                }
            },
            onLongClick = { menuExpanded = true },
            shapes = ListItemDefaults.segmentedShapes(index = index, count = count),
            verticalAlignment = Alignment.CenterVertically,
            colors = materialSegmentedListItemColors(),
            leadingContent = {
                Box(modifier = Modifier.size(44.dp)) {
                    Image(
                        painter = rememberDrawablePainter(drawable = app.appIcon),
                        contentDescription = app.appName,
                        modifier = Modifier
                            .size(44.dp)
                            .clip(RoundedCornerShape(12.dp)),
                        contentScale = ContentScale.Crop,
                    )
                    if (hasFreezeError || hasFrozenProcesses) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .offset(x = 3.dp, y = 3.dp)
                                .size(18.dp)
                                .clip(CircleShape)
                                .background(
                                    if (hasFreezeError) {
                                        MaterialTheme.colorScheme.error
                                    } else {
                                        MaterialTheme.colorScheme.tertiaryContainer
                                    },
                                )
                                .border(1.5.dp, itemBgColor, CircleShape),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = if (hasFreezeError) {
                                    Icons.Rounded.PriorityHigh
                                } else {
                                    Icons.Rounded.AcUnit
                                },
                                contentDescription = null,
                                modifier = Modifier.size(11.dp),
                                tint = if (hasFreezeError) {
                                    MaterialTheme.colorScheme.onError
                                } else {
                                    MaterialTheme.colorScheme.onTertiaryContainer
                                },
                            )
                        }
                    }
                }
            },
            supportingContent = {
                Text(
                    text = subtitleText,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            },
            trailingContent = {
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = getMemSize(app.rss),
                        style = MaterialTheme.typography.titleSmallEmphasized.copy(
                            fontFeatureSettings = "tnum",
                        ),
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Spacer(modifier = Modifier.height(1.dp))
                    Text(
                        text = String.format(Locale.ROOT, "%.2f%%", app.cpuUsage),
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontFeatureSettings = "tnum",
                            fontWeight = if (isActiveCpu) FontWeight.SemiBold else FontWeight.Normal,
                        ),
                        color = if (isActiveCpu) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f)
                        },
                    )
                }
            },
            content = {
                Text(
                    text = app.appName,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            },
        )

        DropdownMenuPopup(
            expanded = menuExpanded,
            onDismissRequest = { menuExpanded = false },
            popupPositionProvider = MenuDefaults.rememberDropdownMenuPopupPositionProvider(
                dropdownMenuAnchorPosition = MenuAnchorPosition.Below,
            ),
        ) {
            DropdownMenuGroup(
                shapes = MenuDefaults.groupShape(index = 0, count = 1),
            ) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.monitor_action_edit_config)) },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Rounded.Tune,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp),
                        )
                    },
                    shape = MenuDefaults.itemShape(index = 0, count = 2).shape,
                    onClick = {
                        menuExpanded = false
                        AppContext.enterAppPage(app)
                    },
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.monitor_action_view_processes)) },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Rounded.Memory,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp),
                        )
                    },
                    shape = MenuDefaults.itemShape(index = 1, count = 2).shape,
                    onClick = {
                        menuExpanded = false
                        onViewProcesses()
                    },
                )
            }
        }
    }
}

private fun getMemSize(mem: Long): String {
    val bigDecimal = BigDecimal(mem)
    if (mem < 1000) return "${mem}KB"
    if (mem < 1024000) return "${bigDecimal.divide(BigDecimal(1024), 0, RoundingMode.HALF_UP)}MB"
    return "${bigDecimal.divide(BigDecimal(1048576), 2, RoundingMode.HALF_UP)}GB"
}

private fun sortMonitorApps(apps: List<AppItem>, ascending: Boolean): List<AppItem> = apps.sortedWith(
    compareBy<AppItem> { it.systemApp }
        .thenBy { !it.isFrozen }
        .thenName(ascending),
)

private fun Comparator<AppItem>.thenName(ascending: Boolean): Comparator<AppItem> {
    val nameComparator = compareBy<AppItem> { it.appName.orEmpty().lowercase(Locale.ROOT) }
        .thenBy { it.packageName.orEmpty() }
        .thenBy { it.userId }
    return if (ascending) then(nameComparator) else then(nameComparator.reversed())
}

private fun getNetworkSpeedText(app: AppItem): String? {
    val binder = ApplicationBinder.getInstance() ?: return null
    return try {
        val json = binder.getNetworkSpeed(app.packageName, app.userId)
        val rx = json.substringAfter("\"rx\":").substringBefore(",").trim().toLongOrNull() ?: 0L
        val tx = json.substringAfter("\"tx\":").substringBefore("}").trim().toLongOrNull() ?: 0L
        "↑${formatSpeed(tx)} ↓${formatSpeed(rx)}"
    } catch (_: Throwable) {
        null
    }
}

private fun formatSpeed(bytesPerSec: Long): String {
    if (bytesPerSec < 1024) return "${bytesPerSec}B/s"
    if (bytesPerSec < 1024 * 1024) return "${BigDecimal(bytesPerSec).divide(BigDecimal(1024), 1, RoundingMode.HALF_UP)}KB/s"
    return "${BigDecimal(bytesPerSec).divide(BigDecimal(1048576), 2, RoundingMode.HALF_UP)}MB/s"
}
