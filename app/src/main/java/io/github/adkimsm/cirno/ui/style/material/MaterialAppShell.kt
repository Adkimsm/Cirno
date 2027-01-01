package io.github.adkimsm.cirno.ui.style.material

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.MenuOpen
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ShortNavigationBar
import androidx.compose.material3.ShortNavigationBarItem
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.WideNavigationRail
import androidx.compose.material3.WideNavigationRailDefaults
import androidx.compose.material3.WideNavigationRailItem
import androidx.compose.material3.WideNavigationRailValue
import androidx.compose.material3.rememberWideNavigationRailState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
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
import io.github.adkimsm.cirno.ui.core.utils.shouldShowSplitPane
import io.github.adkimsm.cirno.ui.core.viewmodel.UiViewModels
import io.github.adkimsm.cirno.ui.style.material.component.materialPageContainerColor
import io.github.adkimsm.cirno.ui.style.material.page.MaterialAboutPage
import io.github.adkimsm.cirno.ui.style.material.page.MaterialAppPage
import io.github.adkimsm.cirno.ui.style.material.page.MaterialInfoPage
import io.github.adkimsm.cirno.ui.style.material.page.MaterialLogPage
import io.github.adkimsm.cirno.ui.style.material.page.MaterialMonitorPage
import io.github.adkimsm.cirno.ui.style.material.page.MaterialSettingsPage
import kotlinx.coroutines.launch

private data class MaterialNavItem(
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
)

@Composable
fun MaterialAppShell(
    active: Boolean,
    padding: PaddingValues,
) {
    val tabs = remember(active) { MainTab.forActive(active) }
    val pagerState = rememberPagerState(pageCount = { tabs.size })
    val mainPagerState = rememberMainPagerState(pagerState, useCustomPixelScroll = false)
    LaunchedEffect(mainPagerState.pagerState.currentPage) {
        mainPagerState.syncPage()
    }

    val navController = rememberSharedNavController()
    val isWideScreen = shouldShowSplitPane()
    val navigationItems = remember(tabs) {
        tabs.map { tab ->
            when (tab) {
                MainTab.Info -> MaterialNavItem(
                    label = AppContext.context.getString(R.string.main),
                    selectedIcon = Icons.Rounded.Home,
                    unselectedIcon = Icons.Outlined.Home,
                )
                MainTab.Apps -> MaterialNavItem(
                    label = AppContext.context.getString(R.string.app_list),
                    selectedIcon = Icons.Rounded.Apps,
                    unselectedIcon = Icons.Outlined.Apps,
                )
                MainTab.Monitor -> MaterialNavItem(
                    label = AppContext.context.getString(R.string.running_list),
                    selectedIcon = Icons.Rounded.Memory,
                    unselectedIcon = Icons.Outlined.Memory,
                )
                MainTab.Settings -> MaterialNavItem(
                    label = AppContext.context.getString(R.string.settings),
                    selectedIcon = Icons.Rounded.Settings,
                    unselectedIcon = Icons.Outlined.Settings,
                )
            }
        }
    }

    NavigationShellBackHandler(
        isBackEnabled = rememberMainPagerBackEnabled(mainPagerState.selectedPage, navController),
        onBackCompleted = { mainPagerState.animateToPage(0) },
    )

    CompositionLocalProvider(
        LocalNavigator provides navController,
        LocalMainPagerState provides mainPagerState,
        LocalIsWideScreen provides isWideScreen,
    ) {
        val appState = LocalAppState.current
        Box(modifier = Modifier.fillMaxSize()) {
            Surface(color = materialPageContainerColor()) {
                SharedNavDisplay(
                    controller = navController,
                    appState = appState,
                    mainContent = {
                        MaterialHome(
                            active = active,
                            tabs = tabs,
                            padding = padding,
                            navigationItems = navigationItems,
                            mainPagerState = mainPagerState,
                        )
                    },
                    aboutContent = { MaterialAboutPage(padding = padding) },
                    logContent = { MaterialLogPage(padding = padding) },
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun MaterialHome(
    active: Boolean,
    tabs: List<MainTab>,
    padding: PaddingValues,
    navigationItems: List<MaterialNavItem>,
    mainPagerState: MainPagerState,
) {
    val isWideScreen = LocalIsWideScreen.current
    val railState = rememberWideNavigationRailState()
    val railScope = rememberCoroutineScope()

    Scaffold(
        containerColor = materialPageContainerColor(),
        contentWindowInsets = WindowInsets.systemBars.union(WindowInsets.displayCutout),
        bottomBar = {
            if (!isWideScreen) {
                ShortNavigationBar(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                ) {
                    navigationItems.forEachIndexed { index, item ->
                        val selected = mainPagerState.selectedPage == index
                        ShortNavigationBarItem(
                            selected = selected,
                            onClick = { mainPagerState.animateToPage(index) },
                            icon = {
                                Icon(
                                    imageVector = if (selected) item.selectedIcon else item.unselectedIcon,
                                    contentDescription = item.label,
                                )
                            },
                            label = { Text(item.label) },
                        )
                    }
                }
            }
        },
    ) { innerPadding ->
        val pagePadding = PaddingValues(
            top = innerPadding.calculateTopPadding(),
            bottom = padding.calculateBottomPadding() + innerPadding.calculateBottomPadding(),
        )
        if (isWideScreen) {
            val railExpanded = railState.targetValue == WideNavigationRailValue.Expanded
            Row(modifier = Modifier.fillMaxSize()) {
                WideNavigationRail(
                    state = railState,
                    colors = WideNavigationRailDefaults.colors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                    ),
                    header = {
                        IconButton(
                            modifier = Modifier.padding(start = 24.dp),
                            onClick = { railScope.launch { railState.toggle() } },
                        ) {
                            Icon(
                                imageVector = if (railExpanded) {
                                    Icons.AutoMirrored.Rounded.MenuOpen
                                } else {
                                    Icons.Rounded.Menu
                                },
                                contentDescription = stringResource(
                                    if (railExpanded) {
                                        R.string.navigation_rail_collapse
                                    } else {
                                        R.string.navigation_rail_expand
                                    }
                                ),
                            )
                        }
                    },
                ) {
                    navigationItems.forEachIndexed { index, item ->
                        val selected = mainPagerState.selectedPage == index
                        WideNavigationRailItem(
                            railExpanded = railExpanded,
                            selected = selected,
                            onClick = { mainPagerState.animateToPage(index) },
                            icon = {
                                Icon(
                                    imageVector = if (selected) item.selectedIcon else item.unselectedIcon,
                                    contentDescription = item.label,
                                )
                            },
                            label = { Text(item.label) },
                        )
                    }
                }
                Box(modifier = Modifier.fillMaxSize()) {
                    MaterialAppPager(
                        active = active,
                        tabs = tabs,
                        padding = pagePadding,
                        pagerState = mainPagerState,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        } else {
            MaterialAppPager(
                active = active,
                tabs = tabs,
                padding = pagePadding,
                pagerState = mainPagerState,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

@Composable
private fun MaterialAppPager(
    active: Boolean,
    tabs: List<MainTab>,
    padding: PaddingValues,
    pagerState: MainPagerState,
    modifier: Modifier = Modifier,
) {
    val appState = LocalAppState.current
    HorizontalPager(
        state = pagerState.pagerState,
        modifier = modifier,
        userScrollEnabled = appState.enablePageUserScroll,
        verticalAlignment = Alignment.Top,
    ) { page ->
        when (tabs[page]) {
            MainTab.Info -> MaterialInfoPage(padding = padding)
            MainTab.Apps -> MaterialAppPage(
                viewModel = UiViewModels.appListViewModel,
                padding = padding,
                visible = pagerState.isPageVisible(page),
            )
            MainTab.Monitor -> MaterialMonitorPage(
                viewModel = UiViewModels.monitorViewModel,
                padding = padding,
                visible = pagerState.isPageVisible(page),
            )
            MainTab.Settings -> MaterialSettingsPage(
                active = active,
                padding = padding,
            )
        }
    }
}
