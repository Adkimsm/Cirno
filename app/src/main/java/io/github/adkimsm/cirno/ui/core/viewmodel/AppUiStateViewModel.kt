package io.github.adkimsm.cirno.ui.core.viewmodel

import android.content.Context
import androidx.lifecycle.ViewModel
import io.github.adkimsm.cirno.ui.core.style.AppState
import io.github.adkimsm.cirno.ui.core.utils.UiPrefs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class AppUiStateViewModel : ViewModel() {
    private val _state = MutableStateFlow(AppState())
    val state: StateFlow<AppState> = _state.asStateFlow()
    private var loaded = false

    fun loadFromUiPrefs(context: Context, force: Boolean = false) {
        if (loaded && !force) return
        loaded = true
        val prefs = UiPrefs.read(context)
        _state.value = AppState(
            uiStyle = prefs.uiStyle,
            navigationStyle = prefs.navigationStyle,
            colorMode = prefs.colorMode,
            themeKeyColor = prefs.themeKeyColor,
            themeColorSpec = prefs.themeColorSpec,
            themePaletteStyle = prefs.themePaletteStyle,
            blur = prefs.blur,
        )
    }

    fun update(transform: (AppState) -> AppState) {
        _state.value = transform(_state.value)
    }
}
