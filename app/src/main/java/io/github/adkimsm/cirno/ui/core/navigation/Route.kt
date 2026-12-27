package io.github.adkimsm.cirno.ui.core.navigation

sealed interface Route {
    data object Main : Route
    data object About : Route
    data object Log : Route
}
