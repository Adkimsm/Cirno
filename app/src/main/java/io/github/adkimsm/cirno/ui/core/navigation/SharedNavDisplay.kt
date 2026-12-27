package io.github.adkimsm.cirno.ui.core.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshots.SnapshotStateList
import io.github.adkimsm.cirno.ui.core.style.AppState
import kotlinx.serialization.Serializable
import top.yukonga.miuix.kmp.nav.core.NavDisplay
import top.yukonga.miuix.kmp.nav.core.NavDisplayEffects
import top.yukonga.miuix.kmp.nav.core.NavKey
import top.yukonga.miuix.kmp.nav.core.navBackStackOf
import top.yukonga.miuix.kmp.nav.core.rememberNavSystemCornerRadius

/**
 * 隔离 miuix-nav 的可选公共导航容器适配器。
 *
 * 风格插件可以直接复用 [rememberSharedNavController] 与 [SharedNavDisplay]，
 * 也可以自行实现 [UiNavigator] 接入各自 UI 库的原生导航/转场系统。
 */
@Serializable
private sealed interface MiuixNavRoute : NavKey {
    @Serializable
    data object Main : MiuixNavRoute

    @Serializable
    data object About : MiuixNavRoute

    @Serializable
    data object Log : MiuixNavRoute
}

private fun Route.toMiuixKey(): MiuixNavRoute = when (this) {
    Route.Main -> MiuixNavRoute.Main
    Route.About -> MiuixNavRoute.About
    Route.Log -> MiuixNavRoute.Log
}

private fun NavKey.toRoute(): Route? = when (this) {
    MiuixNavRoute.Main -> Route.Main
    MiuixNavRoute.About -> Route.About
    MiuixNavRoute.Log -> Route.Log
    else -> null
}

class SharedNavController internal constructor(
    internal val backStack: SnapshotStateList<NavKey>,
) : UiNavigator {
    override fun push(route: Route) {
        backStack.add(route.toMiuixKey())
    }

    override fun replace(route: Route) {
        val key = route.toMiuixKey()
        if (backStack.isNotEmpty()) {
            backStack[backStack.lastIndex] = key
        } else {
            backStack.add(key)
        }
    }

    override fun pop() {
        if (backStack.size > 1) {
            backStack.removeLastOrNull()
        }
    }

    override fun current(): Route? = backStack.lastOrNull()?.toRoute()

    override fun backStackSize(): Int = backStack.size
}

@Composable
fun rememberSharedNavController(initialRoute: Route = Route.Main): SharedNavController {
    val backStack = remember(initialRoute) { navBackStackOf(initialRoute.toMiuixKey()) }
    return remember(backStack) { SharedNavController(backStack) }
}

@Composable
fun SharedNavDisplay(
    controller: SharedNavController,
    appState: AppState,
    mainContent: @Composable () -> Unit,
    aboutContent: @Composable () -> Unit,
    logContent: @Composable () -> Unit,
) {
    val cornerClipRadius = rememberNavSystemCornerRadius()
    val transitionEffects = remember(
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

    NavDisplay(
        backStack = controller.backStack,
        onBack = { controller.pop() },
        effects = transitionEffects,
    ) {
        entry<MiuixNavRoute.Main> { mainContent() }
        entry<MiuixNavRoute.About> { aboutContent() }
        entry<MiuixNavRoute.Log> { logContent() }
    }
}
