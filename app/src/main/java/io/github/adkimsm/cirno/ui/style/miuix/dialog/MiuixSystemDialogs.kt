package io.github.adkimsm.cirno.ui.style.miuix.dialog

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.adkimsm.cirno.R
import io.github.adkimsm.cirno.ui.core.dialog.LegacyMigrationDialogState
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.window.WindowDialog
import kotlin.system.exitProcess

@Composable
internal fun MiuixRootDialog(showDialog: MutableState<Boolean>) {
    WindowDialog(
        title = stringResource(R.string.warning),
        summary = stringResource(R.string.not_root),
        show = showDialog.value,
        onDismissRequest = {
            showDialog.value = false
            exitProcess(0)
        },
    ) {
        TextButton(
            modifier = Modifier.fillMaxWidth(),
            text = stringResource(R.string.ok),
            colors = ButtonDefaults.textButtonColorsPrimary(),
            onClick = {
                showDialog.value = false
                exitProcess(0)
            },
        )
    }
}

@Composable
internal fun MiuixXposedCheckDialog(message: MutableState<String?>) {
    WindowDialog(
        title = stringResource(R.string.warning),
        summary = message.value.orEmpty(),
        show = message.value != null,
        onDismissRequest = {
            message.value = null
            exitProcess(0)
        },
    ) {
        TextButton(
            modifier = Modifier.fillMaxWidth(),
            text = stringResource(R.string.ok),
            colors = ButtonDefaults.textButtonColorsPrimary(),
            onClick = {
                message.value = null
                exitProcess(0)
            },
        )
    }
}

@Composable
internal fun MiuixWelcomeDocDialog(onOpenDoc: () -> Unit) {
    WindowDialog(
        title = stringResource(R.string.welcome_doc_title),
        summary = stringResource(R.string.welcome_doc_message),
        show = true,
        onDismissRequest = {},
    ) {
        TextButton(
            modifier = Modifier.fillMaxWidth(),
            text = stringResource(R.string.welcome_doc_open),
            colors = ButtonDefaults.textButtonColorsPrimary(),
            onClick = onOpenDoc,
        )
    }
}

@Composable
internal fun MiuixDownloadProgressDialog(progress: Int) {
    WindowDialog(
        title = stringResource(R.string.downloading),
        summary = stringResource(R.string.download_progress, progress),
        show = true,
        onDismissRequest = {},
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
                .padding(bottom = 24.dp),
        ) {
            LinearProgressIndicator(
                progress = progress / 100f,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
internal fun MiuixLegacyPackageMigrationDialog(
    state: LegacyMigrationDialogState,
    onAcknowledge: () -> Unit,
    onRetryUninstall: () -> Unit,
    onDismissFailed: () -> Unit,
) {
    val summary = when (state) {
        is LegacyMigrationDialogState.Uninstalled ->
            stringResource(R.string.legacy_migration_uninstalled_message)
        is LegacyMigrationDialogState.Failed ->
            stringResource(R.string.legacy_migration_failed_message, state.error)
    }

    WindowDialog(
        title = stringResource(R.string.legacy_migration_title),
        summary = summary,
        show = true,
        onDismissRequest = {
            if (state is LegacyMigrationDialogState.Failed && !state.retrying) {
                onDismissFailed()
            }
        },
    ) {
        when (state) {
            is LegacyMigrationDialogState.Uninstalled -> {
                TextButton(
                    modifier = Modifier.fillMaxWidth(),
                    text = stringResource(R.string.legacy_migration_acknowledge),
                    colors = ButtonDefaults.textButtonColorsPrimary(),
                    onClick = onAcknowledge,
                )
            }
            is LegacyMigrationDialogState.Failed -> {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    TextButton(
                        modifier = Modifier.weight(1f),
                        text = stringResource(R.string.close),
                        enabled = !state.retrying,
                        onClick = onDismissFailed,
                    )
                    TextButton(
                        modifier = Modifier.weight(1f),
                        text = stringResource(
                            if (state.retrying) {
                                R.string.legacy_migration_retrying
                            } else {
                                R.string.legacy_migration_retry_uninstall
                            }
                        ),
                        colors = ButtonDefaults.textButtonColorsPrimary(),
                        enabled = !state.retrying,
                        onClick = onRetryUninstall,
                    )
                }
            }
        }
    }
}
