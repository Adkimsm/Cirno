package io.github.adkimsm.cirno

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import io.github.adkimsm.cirno.ui.app.AppTheme
import io.github.adkimsm.cirno.ui.app.UI_STYLE_MATERIAL
import io.github.adkimsm.cirno.ui.app.keyColorFor
import io.github.adkimsm.cirno.ui.ApplicationHome
import io.github.adkimsm.cirno.ui.page.material.MaterialApplicationHome
import io.github.adkimsm.cirno.ui.utils.AppContext
import io.github.adkimsm.cirno.ui.utils.BackgroundManager
import io.github.adkimsm.cirno.ui.utils.RootConfigRepository
import io.github.adkimsm.cirno.ui.utils.UiPrefs

class ApplicationActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppContext.init(this)
        BackgroundManager.init(this)
        enableEdgeToEdge()
        setContent {
            LaunchedEffect(Unit) {
                withContext(Dispatchers.IO) {
                    RootConfigRepository.ensureLoadedIntoMemory()
                }
            }
            AppTheme(
                uiStyle = UiPrefs.getUiStyle(this),
                colorMode = UiPrefs.getColorMode(this),
                keyColor = keyColorFor(UiPrefs.getThemeKeyColor(this)),
                paletteStyle = UiPrefs.getThemePaletteStyle(this),
                colorSpec = UiPrefs.getThemeColorSpec(this),
            ) {
                if (UiPrefs.getUiStyle(this) == UI_STYLE_MATERIAL) {
                    MaterialApplicationHome(this)
                } else {
                    ApplicationHome(this)
                }
            }
        }
    }
}
