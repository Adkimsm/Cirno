package io.github.adkimsm.cirno

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.ViewModelProvider
import io.github.adkimsm.cirno.ui.utils.AppContext
import io.github.adkimsm.cirno.ui.utils.BackgroundManager
import io.github.adkimsm.cirno.ui.utils.PackageEventMonitor
import io.github.adkimsm.cirno.ui.utils.XposedServiceStatus
import io.github.adkimsm.cirno.ui.viewModel.AppListViewModel
import io.github.adkimsm.cirno.ui.viewModel.AppUiStateViewModel
import io.github.adkimsm.cirno.ui.viewModel.LogViewModel
import io.github.adkimsm.cirno.ui.viewModel.MonitorViewModel
import io.github.adkimsm.cirno.ui.app.App

class MainActivity : ComponentActivity() {
    object AppListViewModelSingleton {
        val appListViewModel: AppListViewModel by lazy { AppListViewModel() }
    }

    object MonitorViewModelSingleton {
        val monitorViewModel: MonitorViewModel by lazy { MonitorViewModel() }
    }

    object LogViewModelSingleton {
        val logViewModel: LogViewModel by lazy { LogViewModel() }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppContext.init(this)
        PackageEventMonitor.start()
        XposedServiceStatus.start()
        BackgroundManager.init(this)
        enableEdgeToEdge()
        val appUiStateViewModel = ViewModelProvider(this)[AppUiStateViewModel::class.java]
        setContent {
            App(active = true, appUiStateViewModel = appUiStateViewModel)
        }
    }
}
