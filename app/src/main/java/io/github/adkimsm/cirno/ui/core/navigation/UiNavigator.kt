package io.github.adkimsm.cirno.ui.core.navigation

import androidx.compose.runtime.staticCompositionLocalOf

/**
 * 风格无关的页面栈导航抽象。
 * 风格壳层既可直接复用 [SharedNavDisplay]（底层封装 `miuix-nav`），
 * 也可自行实现本接口接入新 UI 库自带的导航与转场体系。
 */
interface UiNavigator {
    fun push(route: Route)
    fun replace(route: Route)
    fun pop()
    fun current(): Route?
    fun backStackSize(): Int
}

val LocalNavigator = staticCompositionLocalOf<UiNavigator> {
    error("No UiNavigator provided!")
}
