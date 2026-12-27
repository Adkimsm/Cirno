package io.github.adkimsm.cirno.ui.core.style

import android.os.Build
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.staticCompositionLocalOf

fun supportsRenderEffect(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

@Stable
data class AppState(
    val uiStyle: UiStyle = UiStyle.MIUIX,
    val navigationStyle: Int = 0,
    val colorMode: Int = 0,
    val themeKeyColor: Int = 0,
    val themeColorSpec: Int = 0,
    val themePaletteStyle: Int = 0,
    val blur: Boolean = supportsRenderEffect(),
    val enablePageUserScroll: Boolean = false,
    val enableScrollEndHaptic: Boolean = true,
    val enableCornerClip: Boolean = true,
    val enableDim: Boolean = true,
    val blockInputDuringTransition: Boolean = true,
    val popDirectionFollowsSwipeEdge: Boolean = false,
)

val LocalAppState = compositionLocalOf<AppState> {
    error("No AppState provided!")
}

val LocalUpdateAppState = staticCompositionLocalOf<((AppState) -> AppState) -> Unit> {
    error("No AppState updater provided!")
}
