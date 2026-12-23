package io.github.adkimsm.cirno.ui.app

import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import top.yukonga.miuix.kmp.nav.core.NavDisplayEffects
import top.yukonga.miuix.kmp.nav.core.rememberNavSystemCornerRadius
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import io.github.adkimsm.cirno.ui.navigation3.Navigator
import io.github.adkimsm.cirno.ui.navigation3.Route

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
fun rememberMainPagerBackEnabled(selectedPage: Int, navigator: Navigator): Boolean {
    return remember(selectedPage, navigator) {
        derivedStateOf {
            navigator.current() is Route.Main && navigator.backStackSize() == 1 && selectedPage != 0
        }
    }.value
}

@Composable
fun rememberSharedTransitionEffects(appState: AppState): NavDisplayEffects {
    val cornerClipRadius = rememberNavSystemCornerRadius()
    return remember(
        appState.enableCornerClip,
        cornerClipRadius,
        appState.enableDim,
        appState.blockInputDuringTransition,
    ) {
        NavDisplayEffects(
            enableCornerClip = appState.enableCornerClip,
            cornerClipRadius = cornerClipRadius,
            dimAmount = if (appState.enableDim) 0.5f else 0f,
            blockInputDuringTransition = appState.blockInputDuringTransition,
        )
    }
}
