package io.github.adkimsm.cirno.ui.page.material

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconToggleButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.google.accompanist.drawablepainter.rememberDrawablePainter
import io.github.adkimsm.cirno.R
import io.github.adkimsm.cirno.configs.checkers.AppConfigs
import io.github.adkimsm.cirno.entity.AppItem
import io.github.adkimsm.cirno.ui.page.rememberAppListScreenState
import io.github.adkimsm.cirno.ui.utils.AppContext
import io.github.adkimsm.cirno.ui.utils.rememberAppListIcon
import io.github.adkimsm.cirno.ui.viewModel.AppListViewModel
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun MaterialAppPage(
    viewModel: AppListViewModel,
    padding: PaddingValues,
    visible: Boolean,
) {
    val screenState = rememberAppListScreenState(viewModel, visible)
    val apps = screenState.filteredApps
    val searchValue = screenState.searchValue
    val type = screenState.type
    val updatedApps = screenState.updatedApps
    var searchExpanded by rememberSaveable { mutableStateOf(false) }
    var sortAscending by rememberSaveable { mutableStateOf(true) }
    var isRefreshing by remember { mutableStateOf(false) }

    LaunchedEffect(isRefreshing) {
        if (!isRefreshing) return@LaunchedEffect
        viewModel.update().join()
        isRefreshing = false
    }

    val sortedApps = remember(apps, sortAscending) {
        sortConfiguredApps(apps, sortAscending)
    }
    val filterOptions = stringArrayResource(R.array.dropdownOptions)

    MaterialPageScaffold(
        title = stringResource(R.string.app_list),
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
                Column {
                    MaterialPillSearchBar(
                        query = searchValue,
                        onQueryChange = { viewModel.updateByQuery(it, type) },
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                }
            }
            LazyRow(
                modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                itemsIndexed(filterOptions) { index, label ->
                    val selected = type == index
                    FilterChip(
                        selected = selected,
                        onClick = { viewModel.updateByQuery(type = index) },
                        label = { Text(text = label) },
                        leadingIcon = if (selected) {
                            {
                                Icon(
                                    imageVector = Icons.Rounded.Check,
                                    contentDescription = null,
                                    modifier = Modifier.size(FilterChipDefaults.IconSize),
                                )
                            }
                        } else {
                            null
                        },
                    )
                }
            }
        },
    ) {
        if (!updatedApps) {
            item(key = "loading") {
                MaterialLoadingIndicator(
                    modifier = Modifier.fillMaxWidth().padding(top = 96.dp),
                )
            }
        } else if (screenState.error) {
            item(key = "load_error") {
                MaterialSurfaceCard(
                    shape = MaterialTheme.shapes.extraLarge,
                    containerColor = MaterialTheme.colorScheme.errorContainer,
                    contentPadding = PaddingValues(24.dp),
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ErrorOutline,
                            contentDescription = null,
                            modifier = Modifier.size(32.dp),
                            tint = MaterialTheme.colorScheme.onErrorContainer,
                        )
                        Text(
                            text = stringResource(R.string.app_list_load_failed),
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                        )
                        FilledTonalButton(onClick = { viewModel.update() }) {
                            Icon(
                                imageVector = Icons.Rounded.Refresh,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.size(8.dp))
                            Text(text = stringResource(R.string.ok))
                        }
                    }
                }
            }
        } else if (sortedApps.isEmpty() && screenState.hasLoadedOnce) {
            item(key = "empty") {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(top = 88.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Apps,
                        contentDescription = null,
                        modifier = Modifier.size(40.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = stringResource(R.string.app_list_empty),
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
                MaterialAppListItem(
                    app = app,
                    index = index,
                    count = count,
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun MaterialAppListItem(
    app: AppItem,
    index: Int,
    count: Int,
) {
    val icon = rememberAppListIcon(app)
    val badge = resolveAppBadge(app)

    SegmentedListItem(
        onClick = { AppContext.enterAppPage(app) },
        shapes = ListItemDefaults.segmentedShapes(index = index, count = count),
        verticalAlignment = Alignment.CenterVertically,
        colors = materialSegmentedListItemColors(),
        leadingContent = {
            Image(
                painter = rememberDrawablePainter(drawable = icon),
                contentDescription = app.appName,
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(12.dp)),
                contentScale = ContentScale.Crop,
            )
        },
        supportingContent = {
            Text(
                text = app.packageName + if (app.userId != 0) "#${app.userId}" else "",
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        trailingContent = badge?.let { (label, containerColor, contentColor) ->
            {
                MaterialTonalPill(
                    text = label,
                    containerColor = containerColor,
                    contentColor = contentColor,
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
}

@Composable
private fun resolveAppBadge(app: AppItem): Triple<String, Color, Color>? {
    val colors = MaterialTheme.colorScheme
    return when {
        app.black -> Triple(stringResource(R.string.black_app), colors.errorContainer, colors.onErrorContainer)
        app.white -> Triple(stringResource(R.string.white_app), colors.primaryContainer, colors.onPrimaryContainer)
        app.backgroundPlay -> Triple(stringResource(R.string.background_play), colors.tertiaryContainer, colors.onTertiaryContainer)
        app.locationCheck != 0 -> Triple(stringResource(R.string.location_check), colors.tertiaryContainer, colors.onTertiaryContainer)
        app.networkCheck -> Triple(stringResource(R.string.netreceive_unfreeze), colors.tertiaryContainer, colors.onTertiaryContainer)
        app.networkSpeedEnabled -> Triple(stringResource(R.string.network_speed_check), colors.tertiaryContainer, colors.onTertiaryContainer)
        app.processConfig -> Triple(stringResource(R.string.process), colors.secondaryContainer, colors.onSecondaryContainer)
        AppConfigs.isValidBackgroundOomAdj(app.backgroundOomAdj) -> Triple(
            stringResource(R.string.background_oom_level_badge, app.backgroundOomAdj),
            colors.secondaryContainer,
            colors.onSecondaryContainer,
        )
        app.backgroundLevel == 1 -> Triple(stringResource(R.string.direct_app), colors.errorContainer, colors.onErrorContainer)
        app.backgroundLevel == 2 -> Triple(stringResource(R.string.foreground_service), colors.secondaryContainer, colors.onSecondaryContainer)
        app.idle -> Triple(stringResource(R.string.battery_opt_exempt), colors.secondaryContainer, colors.onSecondaryContainer)
        else -> null
    }
}

private fun sortConfiguredApps(apps: List<AppItem>, ascending: Boolean): List<AppItem> {
    val nameComparator = compareBy<AppItem> { it.appName.orEmpty().lowercase(Locale.ROOT) }
        .thenBy { it.packageName.orEmpty() }
        .thenBy { it.userId }
    val directionalComparator = if (ascending) nameComparator else nameComparator.reversed()
    return apps.sortedWith(
        compareBy<AppItem> { !it.hasMaterialBadgeConfig() }
            .then(directionalComparator),
    )
}

private fun AppItem.hasMaterialBadgeConfig(): Boolean = black || white || backgroundPlay || locationCheck != 0
    || networkCheck || networkSpeedEnabled || processConfig
    || AppConfigs.isValidBackgroundOomAdj(backgroundOomAdj) || backgroundLevel == 1
    || backgroundLevel == 2 || idle
