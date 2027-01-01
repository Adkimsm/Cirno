package io.github.adkimsm.cirno.ui.style.material.page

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
import androidx.compose.foundation.lazy.rememberLazyListState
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
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import com.google.accompanist.drawablepainter.rememberDrawablePainter
import io.github.adkimsm.cirno.R
import io.github.adkimsm.cirno.entity.AppItem
import io.github.adkimsm.cirno.ui.core.feature.FROZEN_TYPE_SYSTEM_NOT_FLAGGED
import io.github.adkimsm.cirno.ui.core.feature.formatMonitorMemoryKb
import io.github.adkimsm.cirno.ui.core.feature.handleMonitorItemClick
import io.github.adkimsm.cirno.ui.core.feature.rememberMonitorScreenState
import io.github.adkimsm.cirno.ui.core.feature.sortMonitorApps
import io.github.adkimsm.cirno.ui.core.utils.AppContext
import io.github.adkimsm.cirno.ui.core.utils.rememberAppListIcon
import io.github.adkimsm.cirno.ui.core.utils.rememberPaginatedList
import io.github.adkimsm.cirno.ui.core.viewmodel.MonitorViewModel
import io.github.adkimsm.cirno.ui.style.material.component.MaterialLoadingIndicator
import io.github.adkimsm.cirno.ui.style.material.component.MaterialPageScaffold
import io.github.adkimsm.cirno.ui.style.material.component.MaterialPillSearchBar
import io.github.adkimsm.cirno.ui.style.material.component.materialItemContainerColor
import io.github.adkimsm.cirno.ui.style.material.component.materialSegmentedListItemColors
import io.github.adkimsm.cirno.ui.style.material.component.rememberEndAlignedMenuPositionProvider
import io.github.adkimsm.cirno.ui.style.material.dialog.MaterialRunningProcessDialog
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun MaterialMonitorPage(
    viewModel: MonitorViewModel,
    padding: PaddingValues,
    visible: Boolean,
) {
    val screenState = rememberMonitorScreenState(viewModel, visible)
    var searchExpanded by rememberSaveable { mutableStateOf(false) }
    var sortAscending by rememberSaveable { mutableStateOf(true) }

    val sortedApps = remember(screenState.filteredApps, sortAscending) {
        sortMonitorApps(screenState.filteredApps, sortAscending)
    }
    val lazyListState = rememberLazyListState()
    val paginatedApps = rememberPaginatedList(
        items = sortedApps,
        listState = lazyListState,
        resetKey = screenState.searchValue to sortAscending,
    )

    MaterialPageScaffold(
        title = stringResource(R.string.running_list),
        padding = padding,
        lazyListState = lazyListState,
        isRefreshing = screenState.isRefreshing,
        onRefresh = screenState.onRefresh,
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
                    query = screenState.searchValue,
                    onQueryChange = { viewModel.updateSearch(it) },
                    modifier = Modifier.padding(bottom = 10.dp),
                )
            }
        },
    ) {
        if (!screenState.updatedApps || !screenState.hasLoadedOnce) {
            item(key = "loading") {
                MaterialLoadingIndicator(
                    modifier = Modifier.fillMaxWidth().padding(top = 96.dp),
                )
            }
        } else if (screenState.allApps.isEmpty()) {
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
            val visibleApps = paginatedApps.items
            val count = visibleApps.size
            itemsIndexed(
                items = visibleApps,
                key = { _, it -> it.packageName + "#" + it.userId },
            ) { index, app ->
                MaterialMonitorListItem(
                    app = app,
                    index = index,
                    count = count,
                    onViewProcesses = { screenState.onOpenProcesses(app) },
                )
            }
            if (paginatedApps.hasMore) {
                item(key = "load_more") {
                    MaterialLoadingIndicator(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp),
                        contained = false,
                    )
                }
            }
        }
    }

    screenState.processDialogTarget?.let { target ->
        MaterialRunningProcessDialog(
            app = target,
            onDismissRequest = screenState.onDismissProcesses,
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
    val icon = rememberAppListIcon(app)
    val systemNotFlaggedText = stringResource(R.string.system_not_flagged_but_frozen)
    val networkSpeedFailedText = stringResource(R.string.network_speed_failed)
    val frozenText = "${app.frozenType} ${stringResource(R.string.freezing)}"
    val processSuffix = stringResource(R.string.process)
    val frozenSuffix = stringResource(R.string.is_frozen)
    val frozenWrongText = stringResource(R.string.frozen_wrong)
    val itemBgColor = materialItemContainerColor()
    val hasFreezeError = app.frozenType == FROZEN_TYPE_SYSTEM_NOT_FLAGGED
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
                handleMonitorItemClick(
                    app = app,
                    scope = scope,
                    systemNotFlaggedText = systemNotFlaggedText,
                    networkSpeedFailedText = networkSpeedFailedText,
                    frozenText = frozenText,
                    showMessage = AppContext::showToast,
                )
            },
            onLongClick = { menuExpanded = true },
            shapes = ListItemDefaults.segmentedShapes(index = index, count = count),
            verticalAlignment = Alignment.CenterVertically,
            colors = materialSegmentedListItemColors(),
            leadingContent = {
                Box(modifier = Modifier.size(44.dp)) {
                    Image(
                        painter = rememberDrawablePainter(drawable = icon),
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
                        text = formatMonitorMemoryKb(app.rss),
                        style = MaterialTheme.typography.titleSmallEmphasized.copy(fontFeatureSettings = "tnum"),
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
            popupPositionProvider = rememberEndAlignedMenuPositionProvider(),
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
