package io.github.adkimsm.cirno.ui.core.feature

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.adkimsm.cirno.configs.policy.FreezeExemption
import io.github.adkimsm.cirno.entity.AppItem
import io.github.adkimsm.cirno.provide.ApplicationBinder
import io.github.adkimsm.cirno.ui.core.utils.PackageEventMonitor
import io.github.adkimsm.cirno.ui.core.viewmodel.MonitorViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.math.BigDecimal
import java.math.RoundingMode
import java.util.Locale

private const val MONITOR_POLL_INTERVAL_MS = 1500L
const val FROZEN_TYPE_SYSTEM_NOT_FLAGGED = "SYSTEM_NOT_FLAGGED_BUT_FROZEN"

class MonitorScreenState(
    val filteredApps: List<AppItem>,
    val allApps: List<AppItem>,
    val searchValue: String,
    val updatedApps: Boolean,
    val hasLoadedOnce: Boolean,
    val isRefreshing: Boolean,
    val processDialogTarget: AppItem?,
    val onRefresh: () -> Unit,
    val onOpenProcesses: (AppItem) -> Unit,
    val onDismissProcesses: () -> Unit,
)

@Composable
fun rememberMonitorScreenState(viewModel: MonitorViewModel, visible: Boolean): MonitorScreenState {
    val filteredApps by viewModel.cacheFilterApps.collectAsStateWithLifecycle()
    val allApps by viewModel.filterApps.collectAsStateWithLifecycle()
    val searchValue by viewModel.search.collectAsStateWithLifecycle()
    val updatedApps by viewModel.updatedApps.collectAsStateWithLifecycle()
    val hasLoadedOnce by viewModel.hasLoadedOnce.collectAsStateWithLifecycle()

    val lifecycleOwner = LocalLifecycleOwner.current
    val isActive = remember(lifecycleOwner) {
        mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))
    }
    var isRefreshing by remember { mutableStateOf(false) }
    var processDialogTarget by remember { mutableStateOf<AppItem?>(null) }

    LaunchedEffect(isRefreshing) {
        if (!isRefreshing) return@LaunchedEffect
        viewModel.getMonitorApps(showLoading = false).join()
        isRefreshing = false
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_START) {
                isActive.value = true
            } else if (event == Lifecycle.Event.ON_STOP) {
                isActive.value = false
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val activeAndVisible = isActive.value && visible
    LaunchedEffect(activeAndVisible) {
        if (!activeAndVisible) return@LaunchedEffect
        PackageEventMonitor.start()
        viewModel.getMonitorApps(showLoading = !viewModel.hasLoadedOnce.value).join()
        while (true) {
            delay(MONITOR_POLL_INTERVAL_MS)
            viewModel.getMonitorApps(showLoading = false).join()
        }
    }

    return MonitorScreenState(
        filteredApps = filteredApps,
        allApps = allApps,
        searchValue = searchValue,
        updatedApps = updatedApps,
        hasLoadedOnce = hasLoadedOnce,
        isRefreshing = isRefreshing,
        processDialogTarget = processDialogTarget,
        onRefresh = { isRefreshing = true },
        onOpenProcesses = { processDialogTarget = it },
        onDismissProcesses = { processDialogTarget = null },
    )
}

fun sortMonitorApps(apps: List<AppItem>, ascending: Boolean): List<AppItem> {
    val nameComparator = compareBy<AppItem> { it.appName.orEmpty().lowercase(Locale.ROOT) }
        .thenBy { it.packageName.orEmpty() }
        .thenBy { it.userId }
    val directionalComparator = if (ascending) nameComparator else nameComparator.reversed()
    return apps.sortedWith(
        compareBy<AppItem> { it.systemApp }
            .thenBy { !it.isFrozen }
            .then(directionalComparator),
    )
}

fun formatMonitorMemoryKb(memKb: Long): String {
    val bigDecimal = BigDecimal(memKb)
    if (memKb < 1000) return "${memKb}KB"
    if (memKb < 1024000) return "${bigDecimal.divide(BigDecimal(1024), 0, RoundingMode.HALF_UP)}MB"
    return "${bigDecimal.divide(BigDecimal(1048576), 2, RoundingMode.HALF_UP)}GB"
}

fun formatNetworkSpeed(bytesPerSec: Long): String {
    if (bytesPerSec < 1024) return "${bytesPerSec}B/s"
    if (bytesPerSec < 1024 * 1024) {
        return "${BigDecimal(bytesPerSec).divide(BigDecimal(1024), 1, RoundingMode.HALF_UP)}KB/s"
    }
    return "${BigDecimal(bytesPerSec).divide(BigDecimal(1048576), 2, RoundingMode.HALF_UP)}MB/s"
}

fun loadNetworkSpeedText(app: AppItem): String? {
    val binder = ApplicationBinder.getInstance() ?: return null
    return try {
        val json = binder.getNetworkSpeed(app.packageName, app.userId)
        val rx = json.substringAfter("\"rx\":").substringBefore(",").trim().toLongOrNull() ?: 0L
        val tx = json.substringAfter("\"tx\":").substringBefore("}").trim().toLongOrNull() ?: 0L
        "\u2191${formatNetworkSpeed(tx)} \u2193${formatNetworkSpeed(rx)}"
    } catch (_: Throwable) {
        null
    }
}

fun handleMonitorItemClick(
    app: AppItem,
    scope: CoroutineScope,
    systemNotFlaggedText: String,
    networkSpeedFailedText: String,
    frozenText: String?,
    showMessage: (String) -> Unit,
) {
    when {
        app.networkSpeedEnabled -> {
            scope.launch {
                val speedText = withContext(Dispatchers.IO) { loadNetworkSpeedText(app) }
                showMessage(speedText ?: networkSpeedFailedText)
            }
        }
        app.frozenType == FROZEN_TYPE_SYSTEM_NOT_FLAGGED -> showMessage(systemNotFlaggedText)
        !app.isFrozen -> showMessage(FreezeExemption.fromReason(app.notFrozenReason).displayText)
        frozenText != null -> showMessage(frozenText)
    }
}
