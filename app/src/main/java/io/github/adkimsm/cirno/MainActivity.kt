package io.github.adkimsm.cirno

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.ViewModelProvider
import io.github.adkimsm.cirno.ui.app.App
import io.github.adkimsm.cirno.ui.core.utils.AppContext
import io.github.adkimsm.cirno.ui.core.utils.BackgroundManager
import io.github.adkimsm.cirno.ui.core.utils.PackageEventMonitor
import io.github.adkimsm.cirno.ui.core.utils.XposedServiceStatus
import io.github.adkimsm.cirno.ui.core.viewmodel.AppUiStateViewModel

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppContext.init(this)
        PackageEventMonitor.start()
        XposedServiceStatus.start()
        BackgroundManager.init(this)
        enableEdgeToEdge()
        val appUiStateViewModel = ViewModelProvider(this)[AppUiStateViewModel::class.java]
        appUiStateViewModel.loadFromUiPrefs(this)
        setContent {
            App(active = true, appUiStateViewModel = appUiStateViewModel)
        }
    }
}
