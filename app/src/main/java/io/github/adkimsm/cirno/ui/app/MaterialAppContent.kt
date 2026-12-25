package io.github.adkimsm.cirno.ui.app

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
import androidx.compose.foundation.pager.PagerState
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import io.github.adkimsm.cirno.MainActivity.AppListViewModelSingleton.appListViewModel
import io.github.adkimsm.cirno.MainActivity.MonitorViewModelSingleton.monitorViewModel
import io.github.adkimsm.cirno.R
import io.github.adkimsm.cirno.ui.navigation3.Navigator
import io.github.adkimsm.cirno.ui.navigation3.Route
import io.github.adkimsm.cirno.ui.page.material.MaterialAboutPage
import io.github.adkimsm.cirno.ui.page.material.MaterialAppPage
import io.github.adkimsm.cirno.ui.page.material.MaterialInfoPage
import io.github.adkimsm.cirno.ui.page.material.MaterialLogPage
import io.github.adkimsm.cirno.ui.page.material.MaterialMonitorPage
import io.github.adkimsm.cirno.ui.page.material.MaterialSettingsPage
import io.github.adkimsm.cirno.ui.page.material.materialPageContainerColor
import io.github.adkimsm.cirno.ui.utils.AppContext
import io.github.adkimsm.cirno.ui.utils.shouldShowSplitPane
import top.yukonga.miuix.kmp.nav.core.NavDisplay
import top.yukonga.miuix.kmp.nav.core.navBackStackOf

private data class MaterialNavItem(
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
)

@Composable
fun MaterialAppContent(
    active: Boolean,
    padding: PaddingValues,
) {
    val pageCount = if (active) 4 else 2
    val settingsPageIndex = if (active) 3 else 1
    val pagerState = rememberPagerState(pageCount = { pageCount })
    val mainPagerState = rememberMaterialMainPagerState(pagerState)
    LaunchedEffect(mainPagerState.pagerState.currentPage) {
        mainPagerState.syncPage()
    }

    val backStack = remember { navBackStackOf(Route.Main) }
    val navigator = remember { Navigator(backStack) }
    val isWideScreen = shouldShowSplitPane()
    val navigationItems = remember(active) {
        if (active) {
            listOf(
                MaterialNavItem(
                    label = AppContext.context.getString(R.string.main),
                    selectedIcon = Icons.Rounded.Home,
                    unselectedIcon = Icons.Outlined.Home,
                ),
                MaterialNavItem(
                    label = AppContext.context.getString(R.string.app_list),
                    selectedIcon = Icons.Rounded.Apps,
                    unselectedIcon = Icons.Outlined.Apps,
                ),
                MaterialNavItem(
                    label = AppContext.context.getString(R.string.running_list),
                    selectedIcon = Icons.Rounded.Memory,
                    unselectedIcon = Icons.Outlined.Memory,
                ),
                MaterialNavItem(
                    label = AppContext.context.getString(R.string.settings),
                    selectedIcon = Icons.Rounded.Settings,
                    unselectedIcon = Icons.Outlined.Settings,
                ),
            )
        } else {
            listOf(
                MaterialNavItem(
                    label = AppContext.context.getString(R.string.main),
                    selectedIcon = Icons.Rounded.Home,
                    unselectedIcon = Icons.Outlined.Home,
                ),
                MaterialNavItem(
                    label = AppContext.context.getString(R.string.settings),
                    selectedIcon = Icons.Rounded.Settings,
                    unselectedIcon = Icons.Outlined.Settings,
                ),
            )
        }
    }

    NavigationShellBackHandler(
        isBackEnabled = rememberMainPagerBackEnabled(mainPagerState.selectedPage, navigator),
        onBackCompleted = { mainPagerState.animateToPage(0) },
    )

    CompositionLocalProvider(
        LocalNavigator provides navigator,
        LocalMainPagerState provides rememberMainPagerState(pagerState),
        LocalIsWideScreen provides isWideScreen,
    ) {
        val appState = LocalAppState.current
        val transitionEffects = rememberSharedTransitionEffects(appState)

        Box(modifier = Modifier.fillMaxSize()) {
            Surface(color = materialPageContainerColor()) {
                NavDisplay(
                    backStack = backStack,
                    onBack = { navigator.pop() },
                    effects = transitionEffects,
                ) {
                    sharedNavigationEntries(
                        mainContent = {
                            MaterialHome(
                                padding = padding,
                                navigationItems = navigationItems,
                                mainPagerState = mainPagerState,
                                settingsPageIndex = settingsPageIndex,
                            )
                        },
                        aboutContent = { MaterialAboutPage(padding = padding) },
                        logContent = { MaterialLogPage(padding = padding) },
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun MaterialHome(
    padding: PaddingValues,
    navigationItems: List<MaterialNavItem>,
    mainPagerState: MaterialMainPagerState,
    settingsPageIndex: Int,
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
                            onClick = {
                                railScope.launch { railState.toggle() }
                            },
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
                        active = settingsPageIndex == 3,
                        padding = PaddingValues(
                            top = innerPadding.calculateTopPadding(),
                            bottom = padding.calculateBottomPadding() + innerPadding.calculateBottomPadding(),
                        ),
                        pagerState = mainPagerState,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        } else {
            MaterialAppPager(
                active = settingsPageIndex == 3,
                padding = PaddingValues(
                    top = innerPadding.calculateTopPadding(),
                    bottom = padding.calculateBottomPadding() + innerPadding.calculateBottomPadding(),
                ),
                pagerState = mainPagerState,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

@Composable
private fun MaterialAppPager(
    active: Boolean,
    padding: PaddingValues,
    pagerState: MaterialMainPagerState,
    modifier: Modifier = Modifier,
) {
    val appState = LocalAppState.current
    HorizontalPager(
        state = pagerState.pagerState,
        modifier = modifier,
        userScrollEnabled = appState.enablePageUserScroll,
        verticalAlignment = Alignment.Top,
    ) { page ->
        when (page) {
            0 -> MaterialInfoPage(
                padding = padding,
            )
            1 -> if (active) {
                MaterialAppPage(
                    viewModel = appListViewModel,
                    padding = padding,
                    visible = pagerState.pagerState.currentPage == 1,
                )
            } else {
                MaterialSettingsPage(
                    active = false,
                    padding = padding,
                )
            }
            2 -> if (active) {
                MaterialMonitorPage(
                    viewModel = monitorViewModel,
                    padding = padding,
                )
            } else {
                MaterialSettingsPage(
                    active = true,
                    padding = padding,
                )
            }
            else -> MaterialSettingsPage(
                active = true,
                padding = padding,
            )
        }
    }
}

private class MaterialMainPagerState(
    val pagerState: PagerState,
    private val coroutineScope: CoroutineScope,
) {
    var selectedPage by mutableIntStateOf(pagerState.currentPage)
        private set

    var isNavigating by mutableStateOf(false)
        private set

    private var navJob: Job? = null

    fun animateToPage(targetIndex: Int) {
        if (targetIndex == selectedPage) return
        navJob?.cancel()
        selectedPage = targetIndex
        isNavigating = true

        navJob = coroutineScope.launch {
            val myJob = coroutineContext.job
            try {
                pagerState.animateScrollToPage(targetIndex)
            } finally {
                if (navJob == myJob) {
                    isNavigating = false
                    if (pagerState.currentPage != targetIndex) {
                        selectedPage = pagerState.currentPage
                    }
                }
            }
        }
    }

    fun syncPage() {
        if (!isNavigating && selectedPage != pagerState.currentPage) {
            selectedPage = pagerState.currentPage
        }
    }
}

@Composable
private fun rememberMaterialMainPagerState(
    pagerState: PagerState,
    coroutineScope: CoroutineScope = rememberCoroutineScope(),
): MaterialMainPagerState = remember(pagerState, coroutineScope) {
    MaterialMainPagerState(pagerState, coroutineScope)
}
