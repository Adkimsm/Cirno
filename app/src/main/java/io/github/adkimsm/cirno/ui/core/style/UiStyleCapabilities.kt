package io.github.adkimsm.cirno.ui.core.style

import androidx.compose.runtime.Immutable

@Immutable
data class UiStyleCapabilities(
    val supportsMonet: Boolean = true,
    val supportsNavigationStyle: Boolean = false,
    val supportsBlur: Boolean = false,
    val supportsCustomBackground: Boolean = false,
)
