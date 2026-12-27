package io.github.adkimsm.cirno.ui.core.style

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color

/**
 * 风格无关的动态取色规范；枚举顺序与 `UiPrefs` 持久化索引一一对应，新增项请追加在末尾。
 */
enum class AppColorSpec {
    Spec2021,
    Spec2025,
    ;

    companion object {
        fun fromIndex(index: Int): AppColorSpec = entries.getOrNull(index) ?: Spec2021
    }
}

/**
 * 风格无关的调色板风格；枚举顺序与 `UiPrefs` 持久化索引一一对应，新增项请追加在末尾。
 */
enum class AppPaletteStyle {
    TonalSpot,
    Neutral,
    Vibrant,
    Expressive,
    Rainbow,
    FruitSalad,
    Monochrome,
    Fidelity,
    Content,
    ;

    companion object {
        fun fromIndex(index: Int): AppPaletteStyle = entries.getOrNull(index) ?: Content
    }
}

@Immutable
data class UiThemeConfig(
    val colorMode: Int = 0,
    val keyColor: Color? = null,
    val paletteStyle: AppPaletteStyle = AppPaletteStyle.Content,
    val colorSpec: AppColorSpec = AppColorSpec.Spec2021,
    val smoothRounding: Boolean = false,
) {
    val isMonetEnabled: Boolean
        get() = colorMode in 3..5

    @Composable
    fun isDarkTheme(): Boolean = when (colorMode) {
        1, 4 -> false
        2, 5, 6 -> true
        else -> isSystemInDarkTheme()
    }
}
