package io.github.adkimsm.cirno.ui.core.style

import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import io.github.adkimsm.cirno.ui.core.dialog.LegacyMigrationDialogState

/**
 * 跨层触发的公共弹窗契约（由 `ui/app/App.kt` 或 `ui/core/feature/` 经 `DialogDispatch` 调用）。
 *
 * 注意：
 * - [RootDialog]、[XposedCheckDialog]、[WelcomeDocDialog]、[LegacyPackageMigrationDialog]
 *   与 [BackgroundOomAdjCustomDialog] 会在页面 `Scaffold` 之外挂载；
 *   若 UI 库的弹窗依赖祖先 `Scaffold` 的 OverlayHost（如 Miuix），必须使用独立窗口级弹窗（如 `WindowDialog`），
 *   且直接继承外层 [AppTheme]，不要在弹窗内重包默认 Theme。
 * - 仅由单个页面内部触发的弹窗（如更新弹窗、运行进程弹窗、设置确认弹窗）由各风格页面直接渲染，
 *   并复用 `rememberUpdateDownloadState`、`rememberRunningProcesses`、`HotReloadStateHolder` 等共享状态。
 */
interface UiDialogKit {
    @Composable
    fun RootDialog(showDialog: MutableState<Boolean>)

    @Composable
    fun XposedCheckDialog(message: MutableState<String?>)

    @Composable
    fun WelcomeDocDialog(show: Boolean, onOpenDoc: () -> Unit)

    @Composable
    fun DownloadProgressDialog(show: Boolean, progress: Int)

    @Composable
    fun LegacyPackageMigrationDialog(
        state: LegacyMigrationDialogState?,
        onAcknowledge: () -> Unit,
        onRetryUninstall: () -> Unit,
        onDismissFailed: () -> Unit,
    )

    @Composable
    fun BackgroundOomAdjCustomDialog(
        initialAdj: Int,
        onDismissRequest: () -> Unit,
        onConfirm: (Int) -> Unit,
    )
}
