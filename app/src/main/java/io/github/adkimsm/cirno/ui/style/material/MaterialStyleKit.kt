package io.github.adkimsm.cirno.ui.style.material

import android.os.Build
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import com.materialkolor.PaletteStyle
import com.materialkolor.dynamiccolor.ColorSpec
import com.materialkolor.rememberDynamicColorScheme
import io.github.adkimsm.cirno.ui.core.dialog.LegacyMigrationDialogState
import io.github.adkimsm.cirno.ui.core.feature.AppConfigTarget
import io.github.adkimsm.cirno.ui.core.style.AppColorSpec
import io.github.adkimsm.cirno.ui.core.style.AppPaletteStyle
import io.github.adkimsm.cirno.ui.core.style.UiDialogKit
import io.github.adkimsm.cirno.ui.core.style.UiStyle
import io.github.adkimsm.cirno.ui.core.style.UiStyleCapabilities
import io.github.adkimsm.cirno.ui.core.style.UiStyleKit
import io.github.adkimsm.cirno.ui.core.style.UiThemeConfig
import io.github.adkimsm.cirno.ui.style.material.dialog.MaterialBackgroundOomAdjDialog
import io.github.adkimsm.cirno.ui.style.material.dialog.MaterialDownloadProgressDialog
import io.github.adkimsm.cirno.ui.style.material.dialog.MaterialLegacyPackageMigrationDialog
import io.github.adkimsm.cirno.ui.style.material.dialog.MaterialRootDialog
import io.github.adkimsm.cirno.ui.style.material.dialog.MaterialWelcomeDocDialog
import io.github.adkimsm.cirno.ui.style.material.dialog.MaterialXposedCheckDialog
import io.github.adkimsm.cirno.ui.style.material.page.MaterialApplicationHome

private val WarmLightColorScheme = lightColorScheme(
    primary = Color(0xFF3A6B35),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFBBCFB2),
    onPrimaryContainer = Color(0xFF0D2109),
    secondary = Color(0xFF54634D),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFD7E8CD),
    onSecondaryContainer = Color(0xFF121F0D),
    tertiary = Color(0xFF386668),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFBBECEF),
    onTertiaryContainer = Color(0xFF002022),
    error = Color(0xFFBA1A1A),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF410002),
    background = Color(0xFFF6F7F1),
    onBackground = Color(0xFF1A1C18),
    surface = Color(0xFFF6F7F1),
    onSurface = Color(0xFF1A1C18),
    surfaceVariant = Color(0xFFDFE4D7),
    onSurfaceVariant = Color(0xFF43483E),
    outline = Color(0xFF73796D),
    outlineVariant = Color(0xFFC3C8BC),
    inverseSurface = Color(0xFF2F312C),
    inverseOnSurface = Color(0xFFF0F1EB),
    surfaceDim = Color(0xFFD6D8D0),
    surfaceBright = Color(0xFFF6F7F1),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFEDF0E9),
    surfaceContainer = Color(0xFFE7EAE1),
    surfaceContainerHigh = Color(0xFFE1E4DC),
    surfaceContainerHighest = Color(0xFFDBDED6),
)

private val WarmDarkColorScheme = darkColorScheme(
    primary = Color(0xFFA1D399),
    onPrimary = Color(0xFF1D3719),
    primaryContainer = Color(0xFF334F2D),
    onPrimaryContainer = Color(0xFFBBCFB2),
    secondary = Color(0xFFBBCDB2),
    onSecondary = Color(0xFF273422),
    secondaryContainer = Color(0xFF3D4B37),
    onSecondaryContainer = Color(0xFFD7E8CD),
    tertiary = Color(0xFFA0D0D3),
    onTertiary = Color(0xFF003739),
    tertiaryContainer = Color(0xFF1E4E50),
    onTertiaryContainer = Color(0xFFBBECEF),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6),
    background = Color(0xFF1A1C18),
    onBackground = Color(0xFFE2E3DC),
    surface = Color(0xFF1A1C18),
    onSurface = Color(0xFFE2E3DC),
    surfaceVariant = Color(0xFF43483E),
    onSurfaceVariant = Color(0xFFC3C8BC),
    outline = Color(0xFF8D9387),
    outlineVariant = Color(0xFF43483E),
    inverseSurface = Color(0xFFE2E3DC),
    inverseOnSurface = Color(0xFF1A1C18),
    surfaceDim = Color(0xFF1A1C18),
    surfaceBright = Color(0xFF40423B),
    surfaceContainerLowest = Color(0xFF0F110C),
    surfaceContainerLow = Color(0xFF22241E),
    surfaceContainer = Color(0xFF262922),
    surfaceContainerHigh = Color(0xFF31332D),
    surfaceContainerHighest = Color(0xFF3C3E38),
)

object MaterialStyleKit : UiStyleKit {
    override val style: UiStyle = UiStyle.MATERIAL

    override val capabilities: UiStyleCapabilities = UiStyleCapabilities(
        supportsMonet = true,
        supportsNavigationStyle = false,
        supportsBlur = false,
        supportsCustomBackground = false,
    )

    override val dialogs: UiDialogKit = MaterialDialogKit

    @OptIn(ExperimentalMaterial3ExpressiveApi::class)
    @Composable
    override fun Theme(
        config: UiThemeConfig,
        content: @Composable () -> Unit,
    ) {
        val context = LocalContext.current
        val useDarkMaterial = config.isDarkTheme()
        val materialColors = if (config.isMonetEnabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (config.keyColor == null) {
                val baseScheme = remember(useDarkMaterial, context) {
                    if (useDarkMaterial) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
                }
                rememberDynamicColorScheme(
                    seedColor = Color.Unspecified,
                    isDark = useDarkMaterial,
                    style = config.paletteStyle.toMaterialKolorStyle(),
                    specVersion = config.colorSpec.toMaterialKolorSpec(),
                    primary = baseScheme.primary,
                    secondary = baseScheme.secondary,
                    tertiary = baseScheme.tertiary,
                    neutral = baseScheme.surface,
                    neutralVariant = baseScheme.surfaceVariant,
                    error = baseScheme.error,
                )
            } else {
                rememberDynamicColorScheme(
                    seedColor = config.keyColor,
                    isDark = useDarkMaterial,
                    style = config.paletteStyle.toMaterialKolorStyle(),
                    specVersion = config.colorSpec.toMaterialKolorSpec(),
                )
            }
        } else {
            remember(config.colorMode, useDarkMaterial) {
                if (useDarkMaterial) WarmDarkColorScheme else WarmLightColorScheme
            }
        }

        MaterialExpressiveTheme(
            colorScheme = materialColors,
            motionScheme = MotionScheme.expressive(),
            content = content,
        )
    }

    @Composable
    override fun MainShell(active: Boolean, padding: PaddingValues) {
        MaterialAppShell(active = active, padding = padding)
    }

    @Composable
    override fun ApplicationConfigScreen(target: AppConfigTarget, onBack: () -> Unit) {
        MaterialApplicationHome(target = target, onBack = onBack)
    }
}

private object MaterialDialogKit : UiDialogKit {
    @Composable
    override fun RootDialog(showDialog: MutableState<Boolean>) {
        MaterialRootDialog(showDialog = showDialog)
    }

    @Composable
    override fun XposedCheckDialog(message: MutableState<String?>) {
        MaterialXposedCheckDialog(message = message)
    }

    @Composable
    override fun WelcomeDocDialog(show: Boolean, onOpenDoc: () -> Unit) {
        MaterialWelcomeDocDialog(onOpenDoc = onOpenDoc)
    }

    @Composable
    override fun DownloadProgressDialog(show: Boolean, progress: Int) {
        MaterialDownloadProgressDialog(progress = progress)
    }

    @Composable
    override fun LegacyPackageMigrationDialog(
        state: LegacyMigrationDialogState?,
        onAcknowledge: () -> Unit,
        onRetryUninstall: () -> Unit,
        onDismissFailed: () -> Unit,
    ) {
        if (state == null) return
        MaterialLegacyPackageMigrationDialog(
            state = state,
            onAcknowledge = onAcknowledge,
            onRetryUninstall = onRetryUninstall,
            onDismissFailed = onDismissFailed,
        )
    }

    @Composable
    override fun BackgroundOomAdjCustomDialog(
        initialAdj: Int,
        onDismissRequest: () -> Unit,
        onConfirm: (Int) -> Unit,
    ) {
        MaterialBackgroundOomAdjDialog(
            initialAdj = initialAdj,
            onDismissRequest = onDismissRequest,
            onConfirm = onConfirm,
        )
    }
}

private fun AppPaletteStyle.toMaterialKolorStyle(): PaletteStyle = when (this) {
    AppPaletteStyle.TonalSpot -> PaletteStyle.TonalSpot
    AppPaletteStyle.Neutral -> PaletteStyle.Neutral
    AppPaletteStyle.Vibrant -> PaletteStyle.Vibrant
    AppPaletteStyle.Expressive -> PaletteStyle.Expressive
    AppPaletteStyle.Rainbow -> PaletteStyle.Rainbow
    AppPaletteStyle.FruitSalad -> PaletteStyle.FruitSalad
    AppPaletteStyle.Monochrome -> PaletteStyle.Monochrome
    AppPaletteStyle.Fidelity -> PaletteStyle.Fidelity
    AppPaletteStyle.Content -> PaletteStyle.Content
}

private fun AppColorSpec.toMaterialKolorSpec(): ColorSpec.SpecVersion = when (this) {
    AppColorSpec.Spec2021 -> ColorSpec.SpecVersion.SPEC_2021
    AppColorSpec.Spec2025 -> ColorSpec.SpecVersion.SPEC_2025
}
