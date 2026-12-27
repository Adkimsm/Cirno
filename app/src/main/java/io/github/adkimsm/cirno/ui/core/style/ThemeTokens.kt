package io.github.adkimsm.cirno.ui.core.style

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.graphics.Color

val LocalColorMode = compositionLocalOf { 0 }
val LocalUiStyle = compositionLocalOf { UiStyle.MIUIX }

@Composable
fun AppTheme(
    styleKit: UiStyleKit,
    colorMode: Int = 0,
    keyColor: Color? = null,
    paletteStyle: Int = 0,
    colorSpec: Int = 0,
    smoothRounding: Boolean = true,
    content: @Composable () -> Unit,
) {
    val config = UiThemeConfig(
        colorMode = colorMode,
        keyColor = keyColor,
        paletteStyle = AppPaletteStyle.fromIndex(paletteStyle),
        colorSpec = AppColorSpec.fromIndex(colorSpec),
        smoothRounding = smoothRounding,
    )
    CompositionLocalProvider(
        LocalColorMode provides colorMode,
        LocalUiStyle provides styleKit.style,
        LocalUiStyleKit provides styleKit,
    ) {
        styleKit.Theme(
            config = config,
            content = content,
        )
    }
}

@Composable
fun isInDarkTheme(): Boolean = when (LocalColorMode.current) {
    1, 4 -> false
    2, 5, 6 -> true
    else -> isSystemInDarkTheme()
}

val KeyColors: List<Pair<String, Color>> = listOf(
    "Blue" to Color(0xFF3482FF),
    "Green" to Color(0xFF36D167),
    "Purple" to Color(0xFF7C4DFF),
    "Yellow" to Color(0xFFFFB21D),
    "Orange" to Color(0xFFFF5722),
    "Pink" to Color(0xFFE91E63),
    "Teal" to Color(0xFF00BCD4),
)

fun keyColorFor(index: Int): Color? = if (index <= 0) null else KeyColors.getOrNull(index - 1)?.second

fun themeColorSpecLabel(spec: AppColorSpec): String = when (spec) {
    AppColorSpec.Spec2021 -> "2021"
    AppColorSpec.Spec2025 -> "2025"
}

fun themePaletteStyleLabel(style: AppPaletteStyle): String = when (style) {
    AppPaletteStyle.TonalSpot -> "Tonal spot"
    AppPaletteStyle.Neutral -> "Neutral"
    AppPaletteStyle.Vibrant -> "Vibrant"
    AppPaletteStyle.Expressive -> "Expressive"
    AppPaletteStyle.Rainbow -> "Rainbow"
    AppPaletteStyle.FruitSalad -> "Fruit salad"
    AppPaletteStyle.Monochrome -> "Monochrome"
    AppPaletteStyle.Fidelity -> "Fidelity"
    AppPaletteStyle.Content -> "Content"
}
