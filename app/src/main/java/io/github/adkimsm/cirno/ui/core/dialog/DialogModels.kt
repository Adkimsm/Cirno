package io.github.adkimsm.cirno.ui.core.dialog

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.res.stringResource
import io.github.adkimsm.cirno.R
import io.github.adkimsm.cirno.entity.AppItem
import io.github.adkimsm.cirno.ui.core.utils.AppContext
import io.github.adkimsm.cirno.ui.core.utils.RunningProcessItem
import io.github.adkimsm.cirno.ui.core.utils.RunningProcessRepository
import io.github.adkimsm.cirno.ui.core.utils.RunningProcessSnapshot
import io.github.adkimsm.cirno.ui.core.utils.UiPrefs
import kotlinx.coroutines.delay
import java.math.BigDecimal
import java.math.RoundingMode
import java.util.Locale

private const val RUNNING_PROCESS_REFRESH_INTERVAL_MS = 1500L

sealed interface LegacyMigrationDialogState {
    data object Uninstalled : LegacyMigrationDialogState
    data class Failed(
        val error: String,
        val retrying: Boolean = false,
    ) : LegacyMigrationDialogState
}

fun openDocsUrl(context: Context, uriHandler: UriHandler): Boolean {
    val opened = UiPrefs.openWelcomeDoc(
        openUri = uriHandler::openUri,
        markOpened = { UiPrefs.setWelcomeDocOpened(context, true) },
    )
    if (!opened) {
        AppContext.showToast(context.getString(R.string.welcome_doc_open_failed, UiPrefs.DOCS_URL))
    }
    return opened
}

/**
 * 进程详情弹窗的共享状态持有者。
 * 字段保持 Compose 可观察状态，以便各类宿主弹窗（含 Overlay / Window）在 body lambda 中实时刷新。
 */
class RunningProcessState {
    var snapshot: RunningProcessSnapshot? by mutableStateOf(null)
    var loaded: Boolean by mutableStateOf(false)
    var failed: Boolean by mutableStateOf(false)
}

@Composable
fun rememberRunningProcesses(app: AppItem): RunningProcessState {
    val state = remember(app.packageName, app.userId) { RunningProcessState() }

    LaunchedEffect(app.packageName, app.userId) {
        while (true) {
            val result = RunningProcessRepository.load(app.packageName, app.userId)
            if (result != null) {
                state.snapshot = result
                state.failed = false
            } else {
                state.failed = true
            }
            state.loaded = true
            delay(RUNNING_PROCESS_REFRESH_INTERVAL_MS)
        }
    }

    return state
}

@Composable
fun processDetailText(process: RunningProcessItem): String = stringResource(
    R.string.running_process_detail,
    process.pid,
    formatRssKb(process.rssKb),
    String.format(Locale.ROOT, "%.2f%%", process.cpu),
)

fun formatRssKb(rssKb: Long): String {
    val bigDecimal = BigDecimal(rssKb)
    if (rssKb < 1000) return "${rssKb}KB"
    if (rssKb < 1024000) return bigDecimal.divide(BigDecimal(1024), 0, RoundingMode.HALF_UP).toString() + "MB"
    return bigDecimal.divide(BigDecimal(1048576), 2, RoundingMode.HALF_UP).toString() + "GB"
}
