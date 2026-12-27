package io.github.adkimsm.cirno.ui.style.miuix

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.remember
import io.github.adkimsm.cirno.ui.core.dialog.LegacyMigrationDialogState
import io.github.adkimsm.cirno.ui.core.feature.AppConfigTarget
import io.github.adkimsm.cirno.ui.core.style.AppColorSpec
import io.github.adkimsm.cirno.ui.core.style.AppPaletteStyle
import io.github.adkimsm.cirno.ui.core.style.UiDialogKit
import io.github.adkimsm.cirno.ui.core.style.UiStyle
import io.github.adkimsm.cirno.ui.core.style.UiStyleCapabilities
import io.github.adkimsm.cirno.ui.core.style.UiStyleKit
import io.github.adkimsm.cirno.ui.core.style.UiThemeConfig
import io.github.adkimsm.cirno.ui.core.utils.WindowUtils
import io.github.adkimsm.cirno.ui.style.miuix.dialog.MiuixBackgroundOomAdjDialog
import io.github.adkimsm.cirno.ui.style.miuix.dialog.MiuixDownloadProgressDialog
import io.github.adkimsm.cirno.ui.style.miuix.dialog.MiuixLegacyPackageMigrationDialog
import io.github.adkimsm.cirno.ui.style.miuix.dialog.MiuixRootDialog
import io.github.adkimsm.cirno.ui.style.miuix.dialog.MiuixWelcomeDocDialog
import io.github.adkimsm.cirno.ui.style.miuix.dialog.MiuixXposedCheckDialog
import io.github.adkimsm.cirno.ui.style.miuix.page.MiuixApplicationHome
import top.yukonga.miuix.kmp.squircle.LocalSquircleEnabled
import top.yukonga.miuix.kmp.theme.ColorSchemeMode
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.ThemeColorSpec
import top.yukonga.miuix.kmp.theme.ThemeController
import top.yukonga.miuix.kmp.theme.ThemePaletteStyle

object MiuixStyleKit : UiStyleKit {
    override val style: UiStyle = UiStyle.MIUIX

    override val capabilities: UiStyleCapabilities = UiStyleCapabilities(
        supportsMonet = true,
        supportsNavigationStyle = true,
        supportsBlur = true,
        supportsCustomBackground = true,
    )

    override val dialogs: UiDialogKit = MiuixDialogKit

    override fun showMessage(message: String) {
        WindowUtils.showToast(message)
    }

    @Composable
    override fun Theme(
        config: UiThemeConfig,
        content: @Composable () -> Unit,
    ) {
        val spec = config.colorSpec.toMiuixColorSpec()
        val paletteStyle = config.paletteStyle.toMiuixPaletteStyle()
        val controller = remember(config.colorMode, config.keyColor, spec, paletteStyle) {
            when (config.colorMode) {
                1 -> ThemeController(ColorSchemeMode.Light)
                2 -> ThemeController(ColorSchemeMode.Dark)
                3 -> ThemeController(
                    ColorSchemeMode.MonetSystem,
                    keyColor = config.keyColor,
                    colorSpec = spec,
                    paletteStyle = paletteStyle,
                )
                4 -> ThemeController(
                    ColorSchemeMode.MonetLight,
                    keyColor = config.keyColor,
                    colorSpec = spec,
                    paletteStyle = paletteStyle,
                )
                5 -> ThemeController(
                    ColorSchemeMode.MonetDark,
                    keyColor = config.keyColor,
                    colorSpec = spec,
                    paletteStyle = paletteStyle,
                )
                else -> ThemeController(ColorSchemeMode.System)
            }
        }
        CompositionLocalProvider(LocalSquircleEnabled provides config.smoothRounding) {
            MiuixTheme(controller, content = content)
        }
    }

    @Composable
    override fun MainShell(active: Boolean, padding: PaddingValues) {
        MiuixAppShell(active = active, padding = padding)
    }

    @Composable
    override fun ApplicationConfigScreen(target: AppConfigTarget, onBack: () -> Unit) {
        MiuixApplicationHome(target = target, onBack = onBack)
    }
}

private object MiuixDialogKit : UiDialogKit {
    @Composable
    override fun RootDialog(showDialog: MutableState<Boolean>) {
        MiuixRootDialog(showDialog = showDialog)
    }

    @Composable
    override fun XposedCheckDialog(message: MutableState<String?>) {
        MiuixXposedCheckDialog(message = message)
    }

    @Composable
    override fun WelcomeDocDialog(show: Boolean, onOpenDoc: () -> Unit) {
        MiuixWelcomeDocDialog(onOpenDoc = onOpenDoc)
    }

    @Composable
    override fun DownloadProgressDialog(show: Boolean, progress: Int) {
        MiuixDownloadProgressDialog(progress = progress)
    }

    @Composable
    override fun LegacyPackageMigrationDialog(
        state: LegacyMigrationDialogState?,
        onAcknowledge: () -> Unit,
        onRetryUninstall: () -> Unit,
        onDismissFailed: () -> Unit,
    ) {
        if (state == null) return
        MiuixLegacyPackageMigrationDialog(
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
        MiuixBackgroundOomAdjDialog(
            initialAdj = initialAdj,
            onDismissRequest = onDismissRequest,
            onConfirm = onConfirm,
        )
    }
}

private fun AppColorSpec.toMiuixColorSpec(): ThemeColorSpec = when (this) {
    AppColorSpec.Spec2021 -> ThemeColorSpec.Spec2021
    AppColorSpec.Spec2025 -> ThemeColorSpec.Spec2025
}

private fun AppPaletteStyle.toMiuixPaletteStyle(): ThemePaletteStyle = when (this) {
    AppPaletteStyle.TonalSpot -> ThemePaletteStyle.TonalSpot
    AppPaletteStyle.Neutral -> ThemePaletteStyle.Neutral
    AppPaletteStyle.Vibrant -> ThemePaletteStyle.Vibrant
    AppPaletteStyle.Expressive -> ThemePaletteStyle.Expressive
    AppPaletteStyle.Rainbow -> ThemePaletteStyle.Rainbow
    AppPaletteStyle.FruitSalad -> ThemePaletteStyle.FruitSalad
    AppPaletteStyle.Monochrome -> ThemePaletteStyle.Monochrome
    AppPaletteStyle.Fidelity -> ThemePaletteStyle.Fidelity
    AppPaletteStyle.Content -> ThemePaletteStyle.Content
}
