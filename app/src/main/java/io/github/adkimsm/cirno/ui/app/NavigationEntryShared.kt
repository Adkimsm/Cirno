package io.github.adkimsm.cirno.ui.app

import androidx.compose.runtime.Composable
import io.github.adkimsm.cirno.ui.navigation3.Route
import top.yukonga.miuix.kmp.nav.core.NavEntryBuilder

fun NavEntryBuilder.sharedNavigationEntries(
    mainContent: @Composable () -> Unit,
    aboutContent: @Composable () -> Unit,
    logContent: @Composable () -> Unit,
) {
    entry<Route.Main> { mainContent() }
    entry<Route.About> { aboutContent() }
    entry<Route.Log> { logContent() }
}
