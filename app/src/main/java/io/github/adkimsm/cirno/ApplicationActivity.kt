package io.github.adkimsm.cirno

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import io.github.adkimsm.cirno.ui.app.StyleRegistry
import io.github.adkimsm.cirno.ui.core.feature.AppConfigTarget
import io.github.adkimsm.cirno.ui.core.style.AppTheme
import io.github.adkimsm.cirno.ui.core.style.LocalUiStyleKit
import io.github.adkimsm.cirno.ui.core.style.keyColorFor
import io.github.adkimsm.cirno.ui.core.utils.AppContext
import io.github.adkimsm.cirno.ui.core.utils.BackgroundManager
import io.github.adkimsm.cirno.ui.core.utils.RootConfigRepository
import io.github.adkimsm.cirno.ui.core.utils.UiPrefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class ApplicationActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppContext.init(this)
        BackgroundManager.init(this)
        enableEdgeToEdge()
        val target = AppConfigTarget.fromIntent(intent)
        if (target == null) {
            finish()
            return
        }
        val styleKit = StyleRegistry.kitFor(UiPrefs.getUiStyle(this))
        setContent {
            LaunchedEffect(Unit) {
                withContext(Dispatchers.IO) {
                    RootConfigRepository.ensureLoadedIntoMemory()
                }
            }
            AppTheme(
                styleKit = styleKit,
                colorMode = UiPrefs.getColorMode(this),
                keyColor = keyColorFor(UiPrefs.getThemeKeyColor(this)),
                paletteStyle = UiPrefs.getThemePaletteStyle(this),
                colorSpec = UiPrefs.getThemeColorSpec(this),
            ) {
                LocalUiStyleKit.current.ApplicationConfigScreen(
                    target = target,
                    onBack = ::finish,
                )
            }
        }
    }
}
