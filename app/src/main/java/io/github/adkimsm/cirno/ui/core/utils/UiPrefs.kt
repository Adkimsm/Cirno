package io.github.adkimsm.cirno.ui.core.utils

import android.content.Context
import io.github.adkimsm.cirno.ui.core.style.UiStyle
import io.github.adkimsm.cirno.ui.core.style.supportsRenderEffect

object UiPrefs {
    const val DOCS_URL = "https://cirno.bot.cd"

    private const val PREFS_NAME = "cirno_ui"
    private const val KEY_UI_STYLE = "ui_style"
    private const val KEY_NAVIGATION_STYLE = "navigation_style"
    private const val KEY_COLOR_MODE = "color_mode"
    private const val KEY_THEME_KEY_COLOR = "theme_key_color"
    private const val KEY_THEME_COLOR_SPEC = "theme_color_spec"
    private const val KEY_THEME_PALETTE_STYLE = "theme_palette_style"
    private const val KEY_BLUR = "blur"
    private const val KEY_WELCOME_DOC_OPENED = "welcome_doc_opened"

    data class UiState(
        val uiStyle: UiStyle = UiStyle.MIUIX,
        val navigationStyle: Int = 0,
        val colorMode: Int = 0,
        val themeKeyColor: Int = 0,
        val themeColorSpec: Int = 0,
        val themePaletteStyle: Int = 0,
        val blur: Boolean = supportsRenderEffect(),
    )

    fun read(context: Context): UiState {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return UiState(
            uiStyle = UiStyle.fromId(prefs.getInt(KEY_UI_STYLE, UiStyle.MIUIX.id)),
            navigationStyle = prefs.getInt(KEY_NAVIGATION_STYLE, 0),
            colorMode = prefs.getInt(KEY_COLOR_MODE, 0),
            themeKeyColor = prefs.getInt(KEY_THEME_KEY_COLOR, 0),
            themeColorSpec = prefs.getInt(KEY_THEME_COLOR_SPEC, 0),
            themePaletteStyle = prefs.getInt(KEY_THEME_PALETTE_STYLE, 0),
            blur = prefs.getBoolean(KEY_BLUR, supportsRenderEffect()),
        )
    }

    fun getUiStyle(context: Context): UiStyle =
        UiStyle.fromId(
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getInt(KEY_UI_STYLE, UiStyle.MIUIX.id)
        )

    fun setUiStyle(context: Context, value: UiStyle) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putInt(KEY_UI_STYLE, value.id).apply()
    }

    fun getNavigationStyle(context: Context): Int =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getInt(KEY_NAVIGATION_STYLE, 0)

    fun setNavigationStyle(context: Context, value: Int) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putInt(KEY_NAVIGATION_STYLE, value).apply()
    }

    fun getColorMode(context: Context): Int =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getInt(KEY_COLOR_MODE, 0)

    fun setColorMode(context: Context, value: Int) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putInt(KEY_COLOR_MODE, value).apply()
    }

    fun getThemeKeyColor(context: Context): Int =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getInt(KEY_THEME_KEY_COLOR, 0)

    fun setThemeKeyColor(context: Context, value: Int) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putInt(KEY_THEME_KEY_COLOR, value).apply()
    }

    fun getThemeColorSpec(context: Context): Int =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getInt(KEY_THEME_COLOR_SPEC, 0)

    fun setThemeColorSpec(context: Context, value: Int) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putInt(KEY_THEME_COLOR_SPEC, value).apply()
    }

    fun getThemePaletteStyle(context: Context): Int =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getInt(KEY_THEME_PALETTE_STYLE, 0)

    fun setThemePaletteStyle(context: Context, value: Int) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putInt(KEY_THEME_PALETTE_STYLE, value).apply()
    }

    fun getBlur(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_BLUR, supportsRenderEffect())

    fun setBlur(context: Context, value: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_BLUR, value).apply()
    }

    fun hasOpenedWelcomeDoc(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_WELCOME_DOC_OPENED, false)

    fun setWelcomeDocOpened(context: Context, opened: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_WELCOME_DOC_OPENED, opened).apply()
    }

    internal fun shouldPromptWelcomeDoc(
        hasRoot: Boolean,
        dismissedThisSession: Boolean,
        hasOpenedDoc: Boolean,
    ): Boolean = hasRoot && !dismissedThisSession && !hasOpenedDoc

    internal fun shouldShowWelcomeDocDialog(
        pending: Boolean,
        hasMigrationDialog: Boolean,
        hasXposedCheckDialog: Boolean,
    ): Boolean = pending && !hasMigrationDialog && !hasXposedCheckDialog

    internal fun openWelcomeDoc(
        openUri: (String) -> Unit,
        markOpened: () -> Unit,
    ): Boolean {
        return try {
            openUri(DOCS_URL)
            markOpened()
            true
        } catch (_: Throwable) {
            false
        }
    }
}
