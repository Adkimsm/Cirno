package io.github.adkimsm.cirno.ui.core.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.remember
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState

@Composable
fun NavigationShellBackHandler(
    isBackEnabled: Boolean,
    onBackCompleted: () -> Unit,
) {
    val navEventState = rememberNavigationEventState(NavigationEventInfo.None)
    NavigationBackHandler(
        state = navEventState,
        isBackEnabled = isBackEnabled,
        onBackCompleted = onBackCompleted,
    )
}

@Composable
fun rememberMainPagerBackEnabled(selectedPage: Int, navigator: UiNavigator): Boolean {
    return remember(selectedPage, navigator) {
        derivedStateOf {
            navigator.current() is Route.Main && navigator.backStackSize() == 1 && selectedPage != 0
        }
    }.value
}
