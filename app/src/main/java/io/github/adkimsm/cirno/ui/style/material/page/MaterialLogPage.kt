package io.github.adkimsm.cirno.ui.style.material.page

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.SaveAlt
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.VerticalAlignBottom
import androidx.compose.material.icons.rounded.VerticalAlignTop
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalIconToggleButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.FloatingToolbarDefaults
import androidx.compose.material3.FloatingToolbarExitDirection
import androidx.compose.material3.HorizontalFloatingToolbar
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.adkimsm.cirno.R
import io.github.adkimsm.cirno.ui.core.feature.rememberLogScreenState
import io.github.adkimsm.cirno.ui.core.navigation.LocalNavigator
import io.github.adkimsm.cirno.ui.core.utils.LogEmptyReason
import io.github.adkimsm.cirno.ui.core.viewmodel.LogDisplayLevel
import io.github.adkimsm.cirno.ui.core.viewmodel.UiViewModels
import io.github.adkimsm.cirno.ui.style.material.component.MaterialLoadingIndicator
import io.github.adkimsm.cirno.ui.style.material.component.MaterialPageScaffold
import io.github.adkimsm.cirno.ui.style.material.component.MaterialPillSearchBar
import io.github.adkimsm.cirno.ui.style.material.component.MaterialSurfaceCard
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun MaterialLogPage(
    padding: PaddingValues,
) {
    val logViewModel = UiViewModels.logViewModel
    val navigator = LocalNavigator.current
    val context = LocalContext.current
    val lazyListState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val screenState = rememberLogScreenState(logViewModel)
    val uiState = screenState.uiState
    val filteredLines = screenState.filteredLines
    val toolbarScrollBehavior = FloatingToolbarDefaults.exitAlwaysScrollBehavior(
        exitDirection = FloatingToolbarExitDirection.Bottom,
    )

    val levelItems = listOf(
        stringResource(R.string.log_all) to LogDisplayLevel.All,
        stringResource(R.string.log_debug) to LogDisplayLevel.Debug,
        stringResource(R.string.log_info) to LogDisplayLevel.Info,
        stringResource(R.string.log_warning) to LogDisplayLevel.Warning,
        stringResource(R.string.log_error) to LogDisplayLevel.Error,
    )

    MaterialPageScaffold(
        title = stringResource(R.string.logs_title),
        padding = padding,
        lazyListState = lazyListState,
        extraNestedScrollConnection = toolbarScrollBehavior,
        selectionEnabled = true,
        navigationIcon = {
            IconButton(onClick = { navigator.pop() }) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = stringResource(R.string.back),
                )
            }
        },
        actions = {
            FilledTonalIconToggleButton(
                checked = uiState.searchExpanded,
                onCheckedChange = { logViewModel.setSearchExpanded(it) },
            ) {
                Icon(
                    imageVector = Icons.Rounded.Search,
                    contentDescription = stringResource(R.string.search),
                )
            }
        },
        header = {
            AnimatedVisibility(
                visible = uiState.searchExpanded,
                enter = expandVertically(MaterialTheme.motionScheme.defaultSpatialSpec()) +
                    fadeIn(MaterialTheme.motionScheme.fastEffectsSpec()),
                exit = shrinkVertically(MaterialTheme.motionScheme.fastSpatialSpec()) +
                    fadeOut(MaterialTheme.motionScheme.fastEffectsSpec()),
            ) {
                Column {
                    MaterialPillSearchBar(
                        query = uiState.searchQuery,
                        onQueryChange = logViewModel::updateSearchQuery,
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                }
            }
            LazyRow(
                modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(levelItems, key = { it.second.name }) { (label, level) ->
                    val selected = uiState.selectedLevel == level
                    FilterChip(
                        selected = selected,
                        onClick = { logViewModel.selectLevel(level) },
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
        floatingBar = {
            val showFloatingBar = uiState.isInitialLoadDone && filteredLines.isNotEmpty()
            AnimatedVisibility(
                visible = showFloatingBar,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding(),
                enter = slideInVertically(MaterialTheme.motionScheme.defaultSpatialSpec()) { it / 2 } +
                    fadeIn(MaterialTheme.motionScheme.defaultEffectsSpec()) +
                    scaleIn(MaterialTheme.motionScheme.defaultSpatialSpec(), initialScale = 0.9f),
                exit = slideOutVertically(MaterialTheme.motionScheme.fastSpatialSpec()) { it / 2 } +
                    fadeOut(MaterialTheme.motionScheme.fastEffectsSpec()) +
                    scaleOut(MaterialTheme.motionScheme.fastSpatialSpec(), targetScale = 0.9f),
            ) {
                HorizontalFloatingToolbar(
                    expanded = true,
                    colors = FloatingToolbarDefaults.standardFloatingToolbarColors(),
                    scrollBehavior = toolbarScrollBehavior,
                ) {
                    IconButton(
                        onClick = { scope.launch { lazyListState.animateScrollToItem(0) } },
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.VerticalAlignTop,
                            contentDescription = stringResource(R.string.scroll_to_top),
                        )
                    }
                    IconButton(
                        onClick = {
                            scope.launch {
                                val bottomIndex = if (filteredLines.isEmpty()) 0 else {
                                    lazyListState.layoutInfo.totalItemsCount.minus(1).coerceAtLeast(0)
                                }
                                lazyListState.animateScrollToItem(bottomIndex)
                            }
                        },
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.VerticalAlignBottom,
                            contentDescription = stringResource(R.string.scroll_to_bottom),
                        )
                    }
                    IconButton(onClick = { logViewModel.exportLog(context) }) {
                        Icon(
                            imageVector = Icons.Rounded.SaveAlt,
                            contentDescription = stringResource(R.string.export_log),
                        )
                    }
                }
            }
        },
    ) {
        if (uiState.isLoading && !uiState.isInitialLoadDone) {
            item(key = "loading") {
                MaterialLoadingIndicator(
                    modifier = Modifier.fillMaxWidth().padding(top = 96.dp),
                )
            }
        } else if (uiState.isInitialLoadDone && uiState.allLines.isEmpty()) {
            item(key = "empty") {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(top = 88.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.BugReport,
                        contentDescription = null,
                        modifier = Modifier.size(40.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = materialLogEmptyText(uiState.emptyReason, uiState.emptyReasonDetail),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        } else {
            if (uiState.isTruncated) {
                item(key = "logTruncated") {
                    MaterialSurfaceCard(
                        modifier = Modifier.padding(bottom = 10.dp),
                        containerColor = MaterialTheme.colorScheme.secondaryContainer,
                        shape = MaterialTheme.shapes.large,
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Info,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                            )
                            Text(
                                text = stringResource(R.string.logs_truncated),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                            )
                        }
                    }
                }
            }
            items(filteredLines) { line ->
                MaterialLogLine(line = line)
            }
        }
    }
}

@Composable
private fun materialLogEmptyText(reason: LogEmptyReason?, detail: String?): String {
    val fallback = stringResource(R.string.logs_empty)
    if (reason == null || detail.isNullOrBlank()) return fallback
    return when (reason) {
        LogEmptyReason.ReadFailed -> stringResource(R.string.logs_read_failed, detail)
        LogEmptyReason.FileLogFailed -> stringResource(R.string.logs_file_log_failed, detail)
    }
}

@Composable
private fun MaterialLogLine(line: String) {
    Text(
        text = line,
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
        style = MaterialTheme.typography.bodySmall.copy(
            fontFamily = FontFamily.Monospace,
            lineHeight = 18.sp,
        ),
        color = when (logLevelOf(line)) {
            LogDisplayLevel.Error -> MaterialTheme.colorScheme.error
            LogDisplayLevel.Warning -> MaterialTheme.colorScheme.tertiary
            LogDisplayLevel.Debug -> MaterialTheme.colorScheme.onSurfaceVariant
            else -> MaterialTheme.colorScheme.onSurface
        },
    )
}

private fun logLevelOf(line: String): LogDisplayLevel? {
    val level = line.substringAfter(" ").substringAfter(" ").substringBefore(" ->")
    return when (level) {
        "错误", "ERROR", "E" -> LogDisplayLevel.Error
        "警告", "WARN", "W" -> LogDisplayLevel.Warning
        "信息", "INFO", "I" -> LogDisplayLevel.Info
        "调试", "DEBUG", "D" -> LogDisplayLevel.Debug
        else -> null
    }
}
