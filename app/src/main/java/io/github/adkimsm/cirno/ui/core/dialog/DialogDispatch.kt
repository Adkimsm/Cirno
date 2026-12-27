package io.github.adkimsm.cirno.ui.core.dialog

import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import io.github.adkimsm.cirno.ui.core.style.LocalUiStyleKit

@Composable
fun RootDialog(showDialog: MutableState<Boolean>) {
    if (!showDialog.value) return
    LocalUiStyleKit.current.dialogs.RootDialog(showDialog)
}

@Composable
fun XposedCheckDialog(message: MutableState<String?>) {
    if (message.value == null) return
    LocalUiStyleKit.current.dialogs.XposedCheckDialog(message)
}

@Composable
fun WelcomeDocDialog(
    show: Boolean,
    onOpenDoc: () -> Unit,
) {
    if (!show) return
    LocalUiStyleKit.current.dialogs.WelcomeDocDialog(show = true, onOpenDoc = onOpenDoc)
}

@Composable
fun DownloadProgressDialog(
    show: Boolean,
    progress: Int,
) {
    if (!show) return
    LocalUiStyleKit.current.dialogs.DownloadProgressDialog(show = true, progress = progress)
}

@Composable
fun LegacyPackageMigrationDialog(
    state: LegacyMigrationDialogState?,
    onAcknowledge: () -> Unit,
    onRetryUninstall: () -> Unit,
    onDismissFailed: () -> Unit,
) {
    if (state == null) return
    LocalUiStyleKit.current.dialogs.LegacyPackageMigrationDialog(
        state = state,
        onAcknowledge = onAcknowledge,
        onRetryUninstall = onRetryUninstall,
        onDismissFailed = onDismissFailed,
    )
}

@Composable
fun BackgroundOomAdjCustomDialog(
    initialAdj: Int,
    onDismissRequest: () -> Unit,
    onConfirm: (Int) -> Unit,
) {
    LocalUiStyleKit.current.dialogs.BackgroundOomAdjCustomDialog(
        initialAdj = initialAdj,
        onDismissRequest = onDismissRequest,
        onConfirm = onConfirm,
    )
}
