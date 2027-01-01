package io.github.adkimsm.cirno.ui.style.miuix

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.exclude
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Alignment.Companion.CenterHorizontally
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kyant.backdrop.backdrops.layerBackdrop
import io.github.adkimsm.cirno.R
import io.github.adkimsm.cirno.ui.core.navigation.LocalIsWideScreen
import io.github.adkimsm.cirno.ui.core.navigation.LocalMainPagerState
import io.github.adkimsm.cirno.ui.core.navigation.LocalNavigator
import io.github.adkimsm.cirno.ui.core.navigation.MainPagerState
import io.github.adkimsm.cirno.ui.core.navigation.MainTab
import io.github.adkimsm.cirno.ui.core.navigation.NavigationShellBackHandler
import io.github.adkimsm.cirno.ui.core.navigation.SharedNavDisplay
import io.github.adkimsm.cirno.ui.core.navigation.rememberMainPagerBackEnabled
import io.github.adkimsm.cirno.ui.core.navigation.rememberMainPagerState
import io.github.adkimsm.cirno.ui.core.navigation.rememberSharedNavController
import io.github.adkimsm.cirno.ui.core.style.LocalAppState
import io.github.adkimsm.cirno.ui.core.utils.AppContext
import io.github.adkimsm.cirno.ui.core.utils.BackgroundManager
import io.github.adkimsm.cirno.ui.core.utils.shouldShowSplitPane
import io.github.adkimsm.cirno.ui.core.viewmodel.UiViewModels
import io.github.adkimsm.cirno.ui.style.miuix.component.BlurredBar
import io.github.adkimsm.cirno.ui.style.miuix.component.FloatingBottomBar
import io.github.adkimsm.cirno.ui.style.miuix.component.FloatingBottomBarItem
import io.github.adkimsm.cirno.ui.style.miuix.component.LocalImageBackdrop
import io.github.adkimsm.cirno.ui.style.miuix.component.MiuixBackground
import io.github.adkimsm.cirno.ui.style.miuix.component.rememberBlurBackdrop
import io.github.adkimsm.cirno.ui.style.miuix.component.textureBlur
import io.github.adkimsm.cirno.ui.style.miuix.page.MiuixAboutPage
import io.github.adkimsm.cirno.ui.style.miuix.page.MiuixAppPage
import io.github.adkimsm.cirno.ui.style.miuix.page.MiuixInfoPage
import io.github.adkimsm.cirno.ui.style.miuix.page.MiuixLogPage
import io.github.adkimsm.cirno.ui.style.miuix.page.MiuixMonitorPage
import io.github.adkimsm.cirno.ui.style.miuix.page.MiuixSettingsPage
import top.yukonga.miuix.kmp.basic.FloatingNavigationBar
import top.yukonga.miuix.kmp.basic.FloatingNavigationBarItem
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.NavigationBar
import top.yukonga.miuix.kmp.basic.NavigationBarDisplayMode
import top.yukonga.miuix.kmp.basic.NavigationBarItem
import top.yukonga.miuix.kmp.basic.NavigationItem
import top.yukonga.miuix.kmp.basic.NavigationRail
import top.yukonga.miuix.kmp.basic.NavigationRailItem
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SnackbarHost
import top.yukonga.miuix.kmp.basic.SnackbarHostState
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.rememberNavigationRailState
import top.yukonga.miuix.kmp.blur.BlendColorEntry
import top.yukonga.miuix.kmp.blur.BlurColors
import top.yukonga.miuix.kmp.blur.LayerBackdrop
import top.yukonga.miuix.kmp.blur.isRenderEffectSupported
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.File
import top.yukonga.miuix.kmp.icon.extended.HorizontalSplit
import top.yukonga.miuix.kmp.icon.extended.Settings
import top.yukonga.miuix.kmp.icon.extended.Tasks
import top.yukonga.miuix.kmp.squircle.squircleClip
import top.yukonga.miuix.kmp.theme.MiuixTheme.colorScheme

private val FloatingNavigationBarCornerRadius = 50.dp

private enum class FloatingNavigationBarAlignment {
    Center,
    Start,
    End,
}

@Composable
fun MiuixAppShell(
    active: Boolean,
    padding: PaddingValues,
) {
    val tabs = remember(active) { MainTab.forActive(active) }
    val appState = LocalAppState.current
    val pagerState = rememberPagerState(pageCount = { tabs.size })
    val mainPagerState = rememberMainPagerState(pagerState, useCustomPixelScroll = true)
    LaunchedEffect(mainPagerState.pagerState.currentPage) {
        mainPagerState.syncPage()
    }

    val navController = rememberSharedNavController()
    val navigationItems = remember(tabs) {
        tabs.map { tab ->
            when (tab) {
                MainTab.Info -> NavigationItem(AppContext.context.getString(R.string.main), MiuixIcons.HorizontalSplit)
                MainTab.Apps -> NavigationItem(AppContext.context.getString(R.string.app_list), MiuixIcons.File)
                MainTab.Monitor -> NavigationItem(AppContext.context.getString(R.string.running_list), MiuixIcons.Tasks)
                MainTab.Settings -> NavigationItem(AppContext.context.getString(R.string.settings), MiuixIcons.Settings)
            }
        }
    }

    NavigationShellBackHandler(
        isBackEnabled = rememberMainPagerBackEnabled(mainPagerState.selectedPage, navController),
        onBackCompleted = { mainPagerState.animateToPage(0) },
    )

    val isWideScreen = shouldShowSplitPane()
    val imageBackdrop = if (appState.blur && BackgroundManager.currentUri != null && isRenderEffectSupported()) {
        rememberLayerBackdrop { drawContent() }
    } else null

    CompositionLocalProvider(
        LocalNavigator provides navController,
        LocalMainPagerState provides mainPagerState,
        LocalIsWideScreen provides isWideScreen,
        LocalImageBackdrop provides imageBackdrop,
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            MiuixBackground(imageBackdrop = imageBackdrop) {
                SharedNavDisplay(
                    controller = navController,
                    appState = appState,
                    mainContent = {
                        MiuixHome(
                            active = active,
                            tabs = tabs,
                            padding = padding,
                            navigationItems = navigationItems,
                            mainPagerState = mainPagerState,
                        )
                    },
                    aboutContent = { MiuixAboutPage(padding = padding) },
                    logContent = { MiuixLogPage(padding = padding) },
                )
            }
        }
    }
}

@Composable
private fun MiuixHome(
    active: Boolean,
    tabs: List<MainTab>,
    padding: PaddingValues,
    navigationItems: List<NavigationItem>,
    mainPagerState: MainPagerState,
) {
    val isWideScreen = LocalIsWideScreen.current
    val layoutDirection = LocalLayoutDirection.current
    val snackbarHostState = remember { SnackbarHostState() }
    Scaffold(
        containerColor = Color.Transparent,
        snackbarHost = {
            if (isWideScreen) {
                SnackbarHost(state = snackbarHostState)
            }
        },
    ) {
        if (isWideScreen) {
            MiuixWideScreenContent(
                active = active,
                tabs = tabs,
                navigationItems = navigationItems,
                layoutDirection = layoutDirection,
                mainPagerState = mainPagerState,
            )
        } else {
            MiuixCompactScreenLayout(
                active = active,
                tabs = tabs,
                navigationItems = navigationItems,
                snackbarHostState = snackbarHostState,
                padding = padding,
                mainPagerState = mainPagerState,
            )
        }
    }
}

@Composable
private fun MiuixWideScreenContent(
    active: Boolean,
    tabs: List<MainTab>,
    navigationItems: List<NavigationItem>,
    layoutDirection: LayoutDirection,
    mainPagerState: MainPagerState,
) {
    val page = mainPagerState.selectedPage
    val backdrop = rememberBlurBackdrop()
    val blurActive = backdrop != null && isRenderEffectSupported()
    val barColor = if (blurActive) Color.Transparent else colorScheme.surface
    val railState = rememberNavigationRailState()
    Row {
        BlurredBar(backdrop, blurActive) {
            NavigationRail(
                modifier = Modifier.background(barColor),
                state = railState,
                color = barColor,
                expandContentDescription = stringResource(R.string.navigation_rail_expand),
                collapseContentDescription = stringResource(R.string.navigation_rail_collapse),
            ) {
                navigationItems.forEachIndexed { index, item ->
                    NavigationRailItem(
                        selected = page == index,
                        onClick = { mainPagerState.animateToPage(index) },
                        icon = item.icon,
                        label = item.label,
                    )
                }
            }
        }
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = Color.Transparent,
            contentWindowInsets = WindowInsets.systemBars.union(
                WindowInsets.displayCutout.exclude(
                    WindowInsets.displayCutout.only(WindowInsetsSides.Start),
                ),
            ),
        ) { innerPadding ->
            Box(modifier = if (backdrop != null) Modifier.layerBackdrop(backdrop) else Modifier) {
                MiuixAppPager(
                    active = active,
                    tabs = tabs,
                    padding = PaddingValues(top = innerPadding.calculateTopPadding()),
                    pagerState = mainPagerState,
                    modifier = Modifier
                        .imePadding()
                        .padding(end = innerPadding.calculateEndPadding(layoutDirection)),
                )
            }
        }
    }
}

@Composable
private fun MiuixCompactScreenLayout(
    active: Boolean,
    tabs: List<MainTab>,
    navigationItems: List<NavigationItem>,
    snackbarHostState: SnackbarHostState,
    padding: PaddingValues,
    mainPagerState: MainPagerState,
) {
    val appState = LocalAppState.current
    val surfaceColor = colorScheme.surface
    val hasBackground = BackgroundManager.currentUri != null
    val backdrop = rememberLayerBackdrop {
        if (!hasBackground) {
            drawRect(surfaceColor)
        } else {
            drawContent()
            drawRect(surfaceColor.copy(alpha = 0.1f))
        }
    }
    val kyantBackdrop = com.kyant.backdrop.backdrops.rememberLayerBackdrop {
        if (!hasBackground) {
            drawRect(surfaceColor)
        } else {
            drawContent()
            drawRect(surfaceColor.copy(alpha = 0.1f))
        }
    }
    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = Color.Transparent,
        bottomBar = {
            MiuixNavigationBar(
                navigationItems = navigationItems,
                mainPagerState = mainPagerState,
                backdrop = backdrop,
                kyantBackdrop = kyantBackdrop,
                modifier = Modifier.padding(bottom = padding.calculateBottomPadding()),
            )
        },
        snackbarHost = {
            SnackbarHost(state = snackbarHostState)
        },
    ) { innerPadding ->
        Box(
            modifier = if (appState.navigationStyle == 2) {
                Modifier.layerBackdrop(kyantBackdrop)
            } else {
                Modifier.layerBackdrop(backdrop)
            },
        ) {
            MiuixAppPager(
                active = active,
                tabs = tabs,
                padding = innerPadding,
                pagerState = mainPagerState,
                modifier = Modifier
                    .padding(
                        top = padding.calculateTopPadding(),
                        start = padding.calculateStartPadding(LocalLayoutDirection.current),
                        end = padding.calculateEndPadding(LocalLayoutDirection.current),
                    )
                    .imePadding(),
            )
        }
    }
}

@Composable
private fun MiuixNavigationBar(
    navigationItems: List<NavigationItem>,
    mainPagerState: MainPagerState,
    backdrop: LayerBackdrop?,
    kyantBackdrop: com.kyant.backdrop.backdrops.LayerBackdrop,
    modifier: Modifier = Modifier,
) {
    val appState = LocalAppState.current
    val blurActive = backdrop != null && isRenderEffectSupported() && appState.blur
    val barColor = if (blurActive) Color.Transparent else colorScheme.surface
    val page = mainPagerState.selectedPage
    AnimatedVisibility(
        visible = appState.navigationStyle == 0,
        enter = fadeIn() + expandVertically(expandFrom = Alignment.Top),
        exit = fadeOut() + shrinkVertically(shrinkTowards = Alignment.Top),
    ) {
        Box(
            modifier = Modifier
                .then(
                    if (blurActive) {
                        Modifier.textureBlur(
                            backdrop = backdrop,
                            colors = BlurColors(
                                blendColors = listOf(
                                    BlendColorEntry(colorScheme.surface.copy(0.8f)),
                                )
                            )
                        )
                    } else {
                        Modifier
                    }
                )
                .background(barColor)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {},
                )
                .then(modifier),
        ) {
            NavigationBar(
                color = barColor,
                mode = NavigationBarDisplayMode.IconAndText,
            ) {
                navigationItems.forEachIndexed { index, item ->
                    NavigationBarItem(
                        selected = page == index,
                        onClick = { mainPagerState.animateToPage(index) },
                        icon = item.icon,
                        label = item.label,
                    )
                }
            }
        }
    }

    AnimatedVisibility(
        visible = appState.navigationStyle == 1,
        enter = fadeIn() + expandVertically(expandFrom = Alignment.Top),
        exit = fadeOut() + shrinkVertically(shrinkTowards = Alignment.Top),
    ) {
        Box(modifier = modifier) {
            FloatingNavigationBar(
                modifier = if (blurActive) {
                    Modifier
                        .squircleClip(cornerRadius = FloatingNavigationBarCornerRadius)
                        .textureBlur(
                            backdrop = backdrop,
                            colors = BlurColors(
                                blendColors = listOf(
                                    BlendColorEntry(colorScheme.surface.copy(0.8f)),
                                )
                            )
                        )
                } else {
                    Modifier
                },
                color = if (blurActive) Color.Transparent else colorScheme.surfaceContainer,
                cornerRadius = FloatingNavigationBarCornerRadius,
                horizontalAlignment = FloatingNavigationBarAlignment.Center.toAlignment(),
            ) {
                navigationItems.forEachIndexed { index, item ->
                    FloatingNavigationBarItem(
                        selected = page == index,
                        onClick = { mainPagerState.animateToPage(index) },
                        icon = item.icon,
                        label = item.label,
                    )
                }
            }
        }
    }

    AnimatedVisibility(
        visible = appState.navigationStyle == 2,
        enter = fadeIn() + expandVertically(expandFrom = Alignment.Top),
        exit = fadeOut() + shrinkVertically(shrinkTowards = Alignment.Top),
    ) {
        Box(modifier = Modifier.fillMaxWidth()) {
            if (!isRenderEffectSupported()) {
                FloatingNavigationBar(
                    horizontalAlignment = FloatingNavigationBarAlignment.Center.toAlignment(),
                ) {
                    navigationItems.forEachIndexed { index, item ->
                        FloatingNavigationBarItem(
                            selected = page == index,
                            onClick = { mainPagerState.animateToPage(index) },
                            icon = item.icon,
                            label = item.label,
                        )
                    }
                }
            } else {
                FloatingBottomBar(
                    modifier = modifier
                        .align(Alignment.BottomCenter)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = {},
                        )
                        .padding(bottom = 12.dp + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()),
                    selectedIndex = { mainPagerState.selectedPage },
                    onSelected = { mainPagerState.animateToPage(it) },
                    backdrop = kyantBackdrop,
                    tabsCount = navigationItems.size,
                    isBlurEnabled = true,
                ) {
                    navigationItems.forEachIndexed { index, item ->
                        FloatingBottomBarItem(
                            onClick = { mainPagerState.animateToPage(index) },
                            modifier = Modifier.defaultMinSize(minWidth = 76.dp),
                        ) {
                            Icon(
                                imageVector = item.icon,
                                contentDescription = item.label,
                                tint = colorScheme.onSurface,
                            )
                            Text(
                                text = item.label,
                                fontSize = 11.sp,
                                lineHeight = 14.sp,
                                color = colorScheme.onSurface,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Visible,
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun FloatingNavigationBarAlignment.toAlignment(): Alignment.Horizontal = when (this) {
    FloatingNavigationBarAlignment.Center -> CenterHorizontally
    FloatingNavigationBarAlignment.Start -> Alignment.Start
    FloatingNavigationBarAlignment.End -> Alignment.End
}

@Composable
private fun MiuixAppPager(
    active: Boolean,
    tabs: List<MainTab>,
    padding: PaddingValues,
    pagerState: MainPagerState,
    modifier: Modifier = Modifier,
) {
    val appState = LocalAppState.current
    val appsTabIndex = remember(tabs) { tabs.indexOf(MainTab.Apps) }
    HorizontalPager(
        state = pagerState.pagerState,
        modifier = modifier,
        userScrollEnabled = appState.enablePageUserScroll,
        verticalAlignment = Alignment.Top,
    ) { page ->
        when (tabs[page]) {
            MainTab.Info -> MiuixInfoPage(
                onNavigateToApps = {
                    if (appsTabIndex >= 0) {
                        pagerState.animateToPage(appsTabIndex)
                    }
                },
                padding = padding,
                scrollEndHaptic = appState.enableScrollEndHaptic,
            )

            MainTab.Apps -> MiuixAppPage(
                viewModel = UiViewModels.appListViewModel,
                padding = padding,
                scrollEndHaptic = appState.enableScrollEndHaptic,
                visible = pagerState.isPageVisible(page),
            )

            MainTab.Monitor -> MiuixMonitorPage(
                viewModel = UiViewModels.monitorViewModel,
                padding = padding,
                scrollEndHaptic = appState.enableScrollEndHaptic,
                visible = pagerState.isPageVisible(page),
            )

            MainTab.Settings -> MiuixSettingsPage(
                active = active,
                padding = padding,
                scrollEndHaptic = appState.enableScrollEndHaptic,
            )
        }
    }
}
