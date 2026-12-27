package io.github.adkimsm.cirno.ui.style.material.component

import androidx.collection.intListOf
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.UnfoldMore
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CheckableDropdownMenuItem
import androidx.compose.material3.ContainedLoadingIndicator
import androidx.compose.material3.DropdownMenuGroup
import androidx.compose.material3.DropdownMenuPopup
import androidx.compose.material3.DropdownMenuPopupPositionProvider
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItemColors
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorPosition
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import io.github.adkimsm.cirno.R
import io.github.adkimsm.cirno.ui.core.style.isInDarkTheme
import io.github.adkimsm.cirno.ui.core.utils.shouldShowSplitPane

@Composable
fun materialPageContainerColor(): Color = if (isInDarkTheme()) {
    MaterialTheme.colorScheme.surface
} else {
    MaterialTheme.colorScheme.surfaceContainer
}

@Composable
fun materialTopBarScrolledColor(): Color = if (isInDarkTheme()) {
    MaterialTheme.colorScheme.surfaceContainerLow
} else {
    MaterialTheme.colorScheme.surfaceContainerHigh
}

@Composable
fun materialItemContainerColor(): Color = if (isInDarkTheme()) {
    MaterialTheme.colorScheme.surfaceContainer
} else {
    MaterialTheme.colorScheme.surfaceContainerLowest
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun materialSegmentedListItemColors(
    containerColor: Color = materialItemContainerColor(),
): ListItemColors = ListItemDefaults.segmentedColors(
    containerColor = containerColor,
    contentColor = MaterialTheme.colorScheme.onSurface,
    leadingContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
    supportingContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
    trailingContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun MaterialPageScaffold(
    title: String,
    padding: PaddingValues,
    subtitle: String? = null,
    lazyListState: LazyListState = rememberLazyListState(),
    scrollBehavior: TopAppBarScrollBehavior = rememberMaterialTopAppBarScrollBehavior(),
    extraNestedScrollConnection: NestedScrollConnection? = null,
    navigationIcon: @Composable () -> Unit = {},
    actions: @Composable RowScope.() -> Unit = {},
    header: (@Composable ColumnScope.() -> Unit)? = null,
    floatingBar: (@Composable BoxScope.() -> Unit)? = null,
    selectionEnabled: Boolean = false,
    isRefreshing: Boolean? = null,
    onRefresh: (() -> Unit)? = null,
    verticalArrangement: Arrangement.Vertical = Arrangement.Top,
    content: LazyListScope.() -> Unit,
) {
    val isMediumScreen = shouldShowSplitPane()
    val scaffoldModifier = Modifier
        .nestedScroll(scrollBehavior.nestedScrollConnection)
        .let { base ->
            if (extraNestedScrollConnection != null) {
                base.nestedScroll(extraNestedScrollConnection)
            } else {
                base
            }
        }

    Scaffold(
        modifier = scaffoldModifier,
        containerColor = materialPageContainerColor(),
        topBar = {
            CirnoLargeTopAppBar(
                title = title,
                subtitle = subtitle,
                scrollBehavior = scrollBehavior,
                navigationIcon = navigationIcon,
                actions = actions,
            )
        },
    ) { innerPadding ->
        val horizontalPadding = if (isMediumScreen) 24.dp else 16.dp
        val contentWidthModifier = if (isMediumScreen) {
            Modifier.fillMaxWidth().widthIn(max = 1040.dp)
        } else {
            Modifier.fillMaxWidth()
        }

        Box(modifier = Modifier.fillMaxSize()) {
            Column(modifier = Modifier.fillMaxSize()) {
                if (header != null) {
                    Column(
                        modifier = contentWidthModifier
                            .align(Alignment.CenterHorizontally)
                            .padding(
                                start = horizontalPadding,
                                end = horizontalPadding,
                                top = innerPadding.calculateTopPadding() + 8.dp,
                            ),
                        content = header,
                    )
                }

                val listTopPadding = if (header != null) 0.dp else innerPadding.calculateTopPadding() + 8.dp
                val listBottomPadding = padding.calculateBottomPadding() + if (floatingBar != null) 96.dp else 24.dp

                val listComposable: @Composable () -> Unit = {
                    val body: @Composable () -> Unit = {
                        LazyColumn(
                            state = lazyListState,
                            modifier = contentWidthModifier.fillMaxSize(),
                            contentPadding = PaddingValues(
                                start = horizontalPadding,
                                end = horizontalPadding,
                                top = listTopPadding,
                                bottom = listBottomPadding,
                            ),
                            verticalArrangement = verticalArrangement,
                            content = content,
                        )
                    }
                    if (selectionEnabled) {
                        SelectionContainer(content = body)
                    } else {
                        body()
                    }
                }

                Box(
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    contentAlignment = Alignment.TopCenter,
                ) {
                    if (isRefreshing != null && onRefresh != null) {
                        val pullToRefreshState = rememberPullToRefreshState()
                        PullToRefreshBox(
                            isRefreshing = isRefreshing,
                            onRefresh = onRefresh,
                            state = pullToRefreshState,
                            modifier = Modifier.fillMaxSize(),
                            contentAlignment = Alignment.TopCenter,
                            indicator = {
                                PullToRefreshDefaults.LoadingIndicator(
                                    state = pullToRefreshState,
                                    isRefreshing = isRefreshing,
                                    modifier = Modifier
                                        .align(Alignment.TopCenter)
                                        .padding(top = listTopPadding),
                                )
                            },
                        ) {
                            listComposable()
                        }
                    } else {
                        listComposable()
                    }
                }
            }

            if (floatingBar != null) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(bottom = padding.calculateBottomPadding() + 16.dp),
                    content = floatingBar,
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun MaterialLoadingIndicator(
    modifier: Modifier = Modifier,
    contained: Boolean = true,
) {
    Box(
        modifier = modifier,
        contentAlignment = Alignment.Center,
    ) {
        if (contained) {
            ContainedLoadingIndicator()
        } else {
            LoadingIndicator()
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun MaterialSectionHeader(
    title: String,
    modifier: Modifier = Modifier,
) {
    Text(
        text = title,
        style = MaterialTheme.typography.titleSmallEmphasized,
        color = MaterialTheme.colorScheme.primary,
        modifier = modifier.padding(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 8.dp),
    )
}

@Composable
fun MaterialSurfaceCard(
    modifier: Modifier = Modifier,
    containerColor: Color = materialItemContainerColor(),
    shape: Shape = MaterialTheme.shapes.large,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    verticalArrangement: Arrangement.Vertical = Arrangement.Top,
    content: @Composable ColumnScope.() -> Unit,
) {
    Card(
        modifier = modifier,
        shape = shape,
        colors = CardDefaults.cardColors(containerColor = containerColor),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(contentPadding),
            verticalArrangement = verticalArrangement,
            content = content,
        )
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun MaterialTonalPill(
    text: String,
    modifier: Modifier = Modifier,
    containerColor: Color = MaterialTheme.colorScheme.secondaryContainer,
    contentColor: Color = MaterialTheme.colorScheme.onSecondaryContainer,
) {
    Surface(
        modifier = modifier,
        shape = CircleShape,
        color = containerColor,
        contentColor = contentColor,
    ) {
        Text(
            text = text,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            style = MaterialTheme.typography.labelSmallEmphasized,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

class MaterialSegmentedScope {
    internal val items = mutableListOf<@Composable (index: Int, count: Int) -> Unit>()

    fun item(content: @Composable (index: Int, count: Int) -> Unit) {
        items.add(content)
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun MaterialSettingsSection(
    title: String? = null,
    modifier: Modifier = Modifier,
    content: MaterialSegmentedScope.() -> Unit,
) {
    val scope = MaterialSegmentedScope().apply(content)
    if (scope.items.isEmpty()) return

    Column(modifier = modifier.fillMaxWidth()) {
        if (title != null) {
            MaterialSectionHeader(title = title)
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .animateContentSize(MaterialTheme.motionScheme.defaultSpatialSpec()),
            verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap),
        ) {
            val count = scope.items.size
            scope.items.forEachIndexed { index, render ->
                render(index, count)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
fun MaterialSegmentedScope.MaterialSwitchItem(
    icon: ImageVector,
    title: String,
    summary: String?,
    checked: Boolean,
    enabled: Boolean = true,
    onCheckedChange: (Boolean) -> Unit,
) {
    item { index, count ->
        SegmentedListItem(
            onClick = { onCheckedChange(!checked) },
            shapes = ListItemDefaults.segmentedShapes(index = index, count = count),
            modifier = Modifier.semantics {
                role = Role.Switch
                toggleableState = ToggleableState(checked)
            },
            enabled = enabled,
            verticalAlignment = Alignment.CenterVertically,
            colors = materialSegmentedListItemColors(),
            leadingContent = {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    modifier = Modifier.size(24.dp),
                )
            },
            supportingContent = summary?.let {
                {
                    Text(
                        text = it,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            },
            trailingContent = {
                Switch(
                    checked = checked,
                    onCheckedChange = null,
                    enabled = enabled,
                    thumbContent = if (checked) {
                        {
                            Icon(
                                imageVector = Icons.Rounded.Check,
                                contentDescription = null,
                                modifier = Modifier.size(SwitchDefaults.IconSize),
                            )
                        }
                    } else {
                        null
                    },
                )
            },
            content = {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                )
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
fun MaterialSegmentedScope.MaterialSliderItem(
    icon: ImageVector,
    title: String,
    valueText: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    steps: Int,
    onValueChange: (Float) -> Unit,
    onValueFinished: () -> Unit,
) {
    item { index, count ->
        val sliderState = remember(valueRange, steps) {
            SliderState(value, steps, valueRange)
        }
        LaunchedEffect(value) {
            if (sliderState.value != value) {
                sliderState.value = value
            }
        }
        SegmentedListItem(
            shapes = ListItemDefaults.segmentedShapes(index = index, count = count),
            verticalAlignment = Alignment.CenterVertically,
            colors = materialSegmentedListItemColors(),
            leadingContent = {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    modifier = Modifier.size(24.dp),
                )
            },
            content = {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.weight(1f).padding(end = 8.dp),
                        )
                        MaterialTonalPill(text = valueText)
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Slider(
                        state = sliderState,
                        onValueChange = { next ->
                            sliderState.value = next
                            onValueChange(next)
                        },
                        onValueChangeFinished = onValueFinished,
                    )
                }
            },
        )
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
fun MaterialSegmentedScope.MaterialDropdownItem(
    icon: ImageVector,
    title: String,
    items: List<String>,
    selectedIndex: Int,
    summary: String? = null,
    colorPreviews: List<Color?>? = null,
    onSelectedIndexChange: (Int) -> Unit,
) {
    item { index, count ->
        var expanded by remember { mutableStateOf(false) }
        val safeSelectedIndex = selectedIndex.coerceIn(0, (items.size - 1).coerceAtLeast(0))
        val selectedLabel = items.getOrNull(safeSelectedIndex).orEmpty()
        val selectedColor = colorPreviews?.getOrNull(safeSelectedIndex)

        Box(modifier = Modifier.fillMaxWidth()) {
            SegmentedListItem(
                onClick = { expanded = true },
                shapes = ListItemDefaults.segmentedShapes(index = index, count = count),
                verticalAlignment = Alignment.CenterVertically,
                colors = materialSegmentedListItemColors(),
                leadingContent = {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        modifier = Modifier.size(24.dp),
                    )
                },
                supportingContent = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (selectedColor != null) {
                            ColorSwatchDot(color = selectedColor)
                        }
                        Text(
                            text = summary ?: selectedLabel,
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                },
                trailingContent = {
                    Icon(
                        imageVector = Icons.Rounded.UnfoldMore,
                        contentDescription = null,
                        modifier = Modifier.size(20.dp),
                    )
                },
                content = {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
            )
            CirnoCheckableDropdownMenu(
                expanded = expanded,
                onDismissRequest = { expanded = false },
                items = items,
                selectedIndex = safeSelectedIndex,
                colorPreviews = colorPreviews,
                onSelect = { selected ->
                    expanded = false
                    onSelectedIndexChange(selected)
                },
            )
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
fun MaterialSegmentedScope.MaterialActionItem(
    icon: ImageVector,
    title: String,
    summary: String? = null,
    enabled: Boolean = true,
    trailingIcon: ImageVector? = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
    trailingContent: (@Composable () -> Unit)? = null,
    onClick: () -> Unit,
) {
    item { index, count ->
        SegmentedListItem(
            onClick = onClick,
            shapes = ListItemDefaults.segmentedShapes(index = index, count = count),
            enabled = enabled,
            verticalAlignment = Alignment.CenterVertically,
            colors = materialSegmentedListItemColors(),
            leadingContent = {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    modifier = Modifier.size(24.dp),
                )
            },
            supportingContent = summary?.let {
                {
                    Text(
                        text = it,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            },
            trailingContent = when {
                trailingContent != null -> trailingContent
                trailingIcon != null -> {
                    {
                        Icon(
                            imageVector = trailingIcon,
                            contentDescription = null,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                }
                else -> null
            },
            content = {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                )
            },
        )
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
fun MaterialSegmentedScope.MaterialInfoItem(
    icon: ImageVector,
    title: String,
    value: String,
    maxLines: Int = 2,
    onClick: (() -> Unit)? = null,
) {
    item { index, count ->
        val shapes = ListItemDefaults.segmentedShapes(index = index, count = count)
        val colors = materialSegmentedListItemColors()
        val leading: @Composable () -> Unit = {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(24.dp),
            )
        }
        val supporting: @Composable () -> Unit = {
            Text(
                text = value,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = maxLines,
                overflow = TextOverflow.Ellipsis,
            )
        }
        val headline: @Composable () -> Unit = {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmallEmphasized,
            )
        }
        if (onClick != null) {
            SegmentedListItem(
                onClick = onClick,
                shapes = shapes,
                verticalAlignment = Alignment.CenterVertically,
                colors = colors,
                leadingContent = leading,
                supportingContent = supporting,
                content = headline,
            )
        } else {
            SegmentedListItem(
                shapes = shapes,
                verticalAlignment = Alignment.CenterVertically,
                colors = colors,
                leadingContent = leading,
                supportingContent = supporting,
                content = headline,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
private val EndAlignedBelowMenuAnchorPosition = MenuAnchorPosition.Custom(
    xCandidates = {
        val endAligned = anchorBounds.right - menuSize.width
        val startAligned = anchorBounds.left
        if (layoutDirection == LayoutDirection.Ltr) {
            intListOf(endAligned, startAligned)
        } else {
            intListOf(startAligned, endAligned)
        }
    },
    yCandidates = {
        intListOf(anchorBounds.bottom, anchorBounds.top - menuSize.height)
    },
)

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun rememberEndAlignedMenuPositionProvider(): DropdownMenuPopupPositionProvider =
    MenuDefaults.rememberDropdownMenuPopupPositionProvider(
        dropdownMenuAnchorPosition = EndAlignedBelowMenuAnchorPosition,
    )

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun CirnoCheckableDropdownMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    items: List<String>,
    selectedIndex: Int,
    colorPreviews: List<Color?>? = null,
    onSelect: (Int) -> Unit,
) {
    DropdownMenuPopup(
        expanded = expanded,
        onDismissRequest = onDismissRequest,
        popupPositionProvider = rememberEndAlignedMenuPositionProvider(),
    ) {
        DropdownMenuGroup(
            shapes = MenuDefaults.groupShape(index = 0, count = 1),
        ) {
            items.forEachIndexed { index, label ->
                val isSelected = index == selectedIndex
                val swatch = colorPreviews?.getOrNull(index)
                CheckableDropdownMenuItem(
                    checked = isSelected,
                    onCheckedChange = { onSelect(index) },
                    text = {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            if (swatch != null) {
                                ColorSwatchDot(color = swatch)
                            }
                            Text(
                                text = label,
                                style = if (isSelected) {
                                    MaterialTheme.typography.labelLargeEmphasized
                                } else {
                                    MaterialTheme.typography.bodyLarge
                                },
                            )
                        }
                    },
                    shapes = MenuDefaults.itemShape(index = index, count = items.size),
                    checkedLeadingIcon = {
                        Icon(
                            imageVector = Icons.Rounded.Check,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                    },
                )
            }
        }
    }
}

@Composable
fun ColorSwatchDot(
    color: Color,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .size(14.dp)
            .clip(CircleShape)
            .background(color)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape),
    )
}

@Composable
fun MaterialPillSearchBar(
    query: String,
    onQueryChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String = stringResource(R.string.search),
) {
    val keyboardController = LocalSoftwareKeyboardController.current
    val textFieldState = rememberTextFieldState(initialText = query)
    val latestOnQueryChange by rememberUpdatedState(onQueryChange)

    LaunchedEffect(query) {
        if (textFieldState.text.toString() != query) {
            textFieldState.setTextAndPlaceCursorAtEnd(query)
        }
    }
    LaunchedEffect(textFieldState) {
        snapshotFlow { textFieldState.text.toString() }.collect { current ->
            latestOnQueryChange(current)
        }
    }

    Surface(
        modifier = modifier.fillMaxWidth().height(52.dp),
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(start = 16.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Rounded.Search,
                contentDescription = null,
                modifier = Modifier.size(22.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(modifier = Modifier.width(12.dp))
            Box(
                modifier = Modifier.weight(1f),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (textFieldState.text.isEmpty()) {
                    Text(
                        text = placeholder,
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                BasicTextField(
                    state = textFieldState,
                    modifier = Modifier.fillMaxWidth(),
                    lineLimits = TextFieldLineLimits.SingleLine,
                    textStyle = MaterialTheme.typography.bodyLarge.copy(
                        color = MaterialTheme.colorScheme.onSurface,
                    ),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    onKeyboardAction = { keyboardController?.hide() },
                )
            }
            if (textFieldState.text.isNotEmpty()) {
                IconButton(
                    onClick = {
                        textFieldState.setTextAndPlaceCursorAtEnd("")
                        onQueryChange("")
                    },
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = stringResource(R.string.clear_search),
                        modifier = Modifier.size(20.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}
