package io.github.adkimsm.cirno.ui.style.material.page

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
import androidx.compose.foundation.lazy.rememberLazyListState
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.google.accompanist.drawablepainter.rememberDrawablePainter
import io.github.adkimsm.cirno.R
import io.github.adkimsm.cirno.entity.AppItem
import io.github.adkimsm.cirno.ui.core.feature.AppBadgeTone
import io.github.adkimsm.cirno.ui.core.feature.label
import io.github.adkimsm.cirno.ui.core.feature.rememberAppListScreenState
import io.github.adkimsm.cirno.ui.core.feature.resolveAppPrimaryBadge
import io.github.adkimsm.cirno.ui.core.feature.sortConfiguredApps
import io.github.adkimsm.cirno.ui.core.utils.AppContext
import io.github.adkimsm.cirno.ui.core.utils.rememberAppListIcon
import io.github.adkimsm.cirno.ui.core.utils.rememberPaginatedList
import io.github.adkimsm.cirno.ui.core.viewmodel.AppListViewModel
import io.github.adkimsm.cirno.ui.style.material.component.MaterialLoadingIndicator
import io.github.adkimsm.cirno.ui.style.material.component.MaterialPageScaffold
import io.github.adkimsm.cirno.ui.style.material.component.MaterialPillSearchBar
import io.github.adkimsm.cirno.ui.style.material.component.MaterialSurfaceCard
import io.github.adkimsm.cirno.ui.style.material.component.MaterialTonalPill
import io.github.adkimsm.cirno.ui.style.material.component.materialSegmentedListItemColors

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
    val lazyListState = rememberLazyListState()
    val paginatedApps = rememberPaginatedList(
        items = sortedApps,
        listState = lazyListState,
        resetKey = Triple(searchValue, type, sortAscending),
    )
    val filterOptions = stringArrayResource(R.array.dropdownOptions)

    MaterialPageScaffold(
        title = stringResource(R.string.app_list),
        padding = padding,
        lazyListState = lazyListState,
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
        if (!updatedApps || (!screenState.hasLoadedOnce && !screenState.error) ||
            (screenState.isLoading && sortedApps.isEmpty() && searchValue.isEmpty())
        ) {
            item(key = "loading") {
                MaterialLoadingIndicator(
                    modifier = Modifier.fillMaxWidth().padding(top = 96.dp),
                )
            }
        } else if (screenState.error && !screenState.isLoading) {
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
        } else if (sortedApps.isEmpty() && screenState.hasLoadedOnce && !screenState.isLoading) {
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
            val visibleApps = paginatedApps.items
            val count = visibleApps.size
            itemsIndexed(
                items = visibleApps,
                key = { _, it -> it.packageName + "#" + it.userId },
            ) { index, app ->
                MaterialAppListItem(
                    app = app,
                    index = index,
                    count = count,
                )
            }
            if (paginatedApps.hasMore || (screenState.isLoading && searchValue.isEmpty())) {
                item(key = "load_more") {
                    MaterialLoadingIndicator(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp),
                        contained = false,
                    )
                }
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
    val badge = resolveAppPrimaryBadge(app)
    val colors = MaterialTheme.colorScheme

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
        trailingContent = badge?.let { spec ->
            {
                val (containerColor, contentColor) = when (spec.tone) {
                    AppBadgeTone.Danger -> colors.errorContainer to colors.onErrorContainer
                    AppBadgeTone.Whitelist -> colors.primaryContainer to colors.onPrimaryContainer
                    AppBadgeTone.Accent -> colors.tertiaryContainer to colors.onTertiaryContainer
                    AppBadgeTone.Secondary -> colors.secondaryContainer to colors.onSecondaryContainer
                }
                MaterialTonalPill(
                    text = spec.label(),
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
