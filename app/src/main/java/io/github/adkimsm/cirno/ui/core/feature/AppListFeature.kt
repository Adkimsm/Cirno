package io.github.adkimsm.cirno.ui.core.feature

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.adkimsm.cirno.R
import io.github.adkimsm.cirno.configs.checkers.AppConfigs
import io.github.adkimsm.cirno.entity.AppItem
import io.github.adkimsm.cirno.ui.core.viewmodel.AppListViewModel
import java.util.Locale

data class AppListScreenState(
    val filteredApps: List<AppItem>,
    val searchValue: String,
    val type: Int,
    val updatedApps: Boolean,
    val isLoading: Boolean,
    val hasLoadedOnce: Boolean,
    val error: Boolean,
)

enum class AppBadgeKind {
    Black,
    White,
    BackgroundPlay,
    LocationCheck,
    NetworkMessage,
    NetworkSpeed,
    ProcessConfig,
    BlockAutostart,
    BackgroundOomAdj,
    DirectApp,
    ForegroundService,
    BatteryOptExempt,
}

enum class AppBadgeTone {
    Danger,
    Whitelist,
    Accent,
    Secondary,
}

data class AppBadgeSpec(
    val kind: AppBadgeKind,
    val tone: AppBadgeTone,
    val oomAdj: Int? = null,
)

fun AppItem.hasPrimaryAppBadgeConfig(): Boolean =
    black || white || backgroundPlay || locationCheck != 0 ||
        networkCheck || networkSpeedEnabled || processConfig || blockAutostart ||
        AppConfigs.isValidBackgroundOomAdj(backgroundOomAdj)

fun resolveAppPrimaryBadge(
    app: AppItem,
    includeBackgroundLevelFallback: Boolean = true,
): AppBadgeSpec? = when {
    app.black -> AppBadgeSpec(AppBadgeKind.Black, AppBadgeTone.Danger)
    app.white -> AppBadgeSpec(AppBadgeKind.White, AppBadgeTone.Whitelist)
    app.backgroundPlay -> AppBadgeSpec(AppBadgeKind.BackgroundPlay, AppBadgeTone.Accent)
    app.locationCheck != 0 -> AppBadgeSpec(AppBadgeKind.LocationCheck, AppBadgeTone.Accent)
    app.networkCheck -> AppBadgeSpec(AppBadgeKind.NetworkMessage, AppBadgeTone.Accent)
    app.networkSpeedEnabled -> AppBadgeSpec(AppBadgeKind.NetworkSpeed, AppBadgeTone.Accent)
    app.processConfig -> AppBadgeSpec(AppBadgeKind.ProcessConfig, AppBadgeTone.Secondary)
    app.blockAutostart -> AppBadgeSpec(AppBadgeKind.BlockAutostart, AppBadgeTone.Danger)
    AppConfigs.isValidBackgroundOomAdj(app.backgroundOomAdj) -> AppBadgeSpec(
        kind = AppBadgeKind.BackgroundOomAdj,
        tone = AppBadgeTone.Secondary,
        oomAdj = app.backgroundOomAdj,
    )
    includeBackgroundLevelFallback && app.backgroundLevel == 1 ->
        AppBadgeSpec(AppBadgeKind.DirectApp, AppBadgeTone.Danger)
    includeBackgroundLevelFallback && app.backgroundLevel == 2 ->
        AppBadgeSpec(AppBadgeKind.ForegroundService, AppBadgeTone.Secondary)
    app.idle -> AppBadgeSpec(AppBadgeKind.BatteryOptExempt, AppBadgeTone.Secondary)
    else -> null
}

@Composable
fun AppBadgeSpec.label(): String = when (kind) {
    AppBadgeKind.Black -> stringResource(R.string.black_app)
    AppBadgeKind.White -> stringResource(R.string.white_app)
    AppBadgeKind.BackgroundPlay -> stringResource(R.string.background_play)
    AppBadgeKind.LocationCheck -> stringResource(R.string.location_check)
    AppBadgeKind.NetworkMessage -> stringResource(R.string.netreceive_unfreeze)
    AppBadgeKind.NetworkSpeed -> stringResource(R.string.network_speed_check)
    AppBadgeKind.ProcessConfig -> stringResource(R.string.process)
    AppBadgeKind.BlockAutostart -> stringResource(R.string.block_autostart)
    AppBadgeKind.BackgroundOomAdj -> stringResource(R.string.background_oom_level_badge, oomAdj ?: 0)
    AppBadgeKind.DirectApp -> stringResource(R.string.direct_app)
    AppBadgeKind.ForegroundService -> stringResource(R.string.foreground_service)
    AppBadgeKind.BatteryOptExempt -> stringResource(R.string.battery_opt_exempt)
}

fun sortConfiguredApps(apps: List<AppItem>, ascending: Boolean): List<AppItem> {
    val nameComparator = compareBy<AppItem> { it.appName.orEmpty().lowercase(Locale.ROOT) }
        .thenBy { it.packageName.orEmpty() }
        .thenBy { it.userId }
    val directionalComparator = if (ascending) nameComparator else nameComparator.reversed()
    return apps.sortedWith(
        compareBy<AppItem> { resolveAppPrimaryBadge(it) == null }
            .then(directionalComparator),
    )
}

@Composable
fun rememberAppListScreenState(viewModel: AppListViewModel, visible: Boolean): AppListScreenState {
    val filteredApps by viewModel.cacheFilterApps.collectAsStateWithLifecycle()
    val searchValue by viewModel.search.collectAsStateWithLifecycle()
    val type by viewModel.type.collectAsStateWithLifecycle()
    val updatedApps by viewModel.updatedApps.collectAsStateWithLifecycle()
    val isLoading by viewModel.isLoading.collectAsStateWithLifecycle()
    val hasLoadedOnce by viewModel.hasLoadedOnce.collectAsStateWithLifecycle()
    val error by viewModel.error.collectAsStateWithLifecycle()

    val lifecycleOwner = LocalLifecycleOwner.current
    val isActive = remember(lifecycleOwner) {
        mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))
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
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    LaunchedEffect(isActive.value, visible) {
        viewModel.setVisible(isActive.value && visible)
    }
    DisposableEffect(viewModel) {
        onDispose { viewModel.setVisible(false) }
    }

    return AppListScreenState(
        filteredApps = filteredApps,
        searchValue = searchValue,
        type = type,
        updatedApps = updatedApps,
        isLoading = isLoading,
        hasLoadedOnce = hasLoadedOnce,
        error = error,
    )
}
