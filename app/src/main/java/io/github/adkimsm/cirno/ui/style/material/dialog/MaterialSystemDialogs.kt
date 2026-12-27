package io.github.adkimsm.cirno.ui.style.material.dialog

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import io.github.adkimsm.cirno.R
import io.github.adkimsm.cirno.ui.core.dialog.LegacyMigrationDialogState
import kotlin.system.exitProcess

@Composable
internal fun MaterialRootDialog(showDialog: MutableState<Boolean>) {
    AlertDialog(
        onDismissRequest = {
            showDialog.value = false
            exitProcess(0)
        },
        icon = { Icon(imageVector = Icons.Rounded.WarningAmber, contentDescription = null) },
        title = { Text(stringResource(R.string.warning)) },
        text = { Text(stringResource(R.string.not_root)) },
        confirmButton = {
            Button(
                onClick = {
                    showDialog.value = false
                    exitProcess(0)
                },
            ) {
                Text(stringResource(R.string.ok))
            }
        },
    )
}

@Composable
internal fun MaterialXposedCheckDialog(message: MutableState<String?>) {
    AlertDialog(
        onDismissRequest = {
            message.value = null
            exitProcess(0)
        },
        icon = { Icon(imageVector = Icons.Rounded.WarningAmber, contentDescription = null) },
        title = { Text(stringResource(R.string.warning)) },
        text = { Text(message.value.orEmpty()) },
        confirmButton = {
            Button(
                onClick = {
                    message.value = null
                    exitProcess(0)
                },
            ) {
                Text(stringResource(R.string.ok))
            }
        },
    )
}

@Composable
internal fun MaterialWelcomeDocDialog(onOpenDoc: () -> Unit) {
    AlertDialog(
        onDismissRequest = {},
        properties = DialogProperties(
            dismissOnBackPress = false,
            dismissOnClickOutside = false,
        ),
        icon = {
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.MenuBook,
                contentDescription = null,
            )
        },
        title = { Text(stringResource(R.string.welcome_doc_title)) },
        text = { Text(stringResource(R.string.welcome_doc_message)) },
        confirmButton = {
            Button(onClick = onOpenDoc) {
                Text(stringResource(R.string.welcome_doc_open))
            }
        },
    )
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun MaterialDownloadProgressDialog(progress: Int) {
    AlertDialog(
        onDismissRequest = {},
        icon = { Icon(imageVector = Icons.Rounded.Download, contentDescription = null) },
        title = { Text(stringResource(R.string.downloading)) },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                LinearWavyProgressIndicator(
                    progress = { (progress / 100f).coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    text = stringResource(R.string.download_progress, progress),
                    modifier = Modifier.padding(top = 14.dp),
                    style = MaterialTheme.typography.labelLargeEmphasized,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {},
    )
}

@Composable
internal fun MaterialLegacyPackageMigrationDialog(
    state: LegacyMigrationDialogState,
    onAcknowledge: () -> Unit,
    onRetryUninstall: () -> Unit,
    onDismissFailed: () -> Unit,
) {
    val canDismissOutside = state is LegacyMigrationDialogState.Failed && !state.retrying
    AlertDialog(
        onDismissRequest = {
            if (canDismissOutside) onDismissFailed()
        },
        properties = DialogProperties(
            dismissOnBackPress = canDismissOutside,
            dismissOnClickOutside = canDismissOutside,
        ),
        icon = {
            Icon(
                imageVector = if (state is LegacyMigrationDialogState.Uninstalled) {
                    Icons.Rounded.CheckCircle
                } else {
                    Icons.Rounded.WarningAmber
                },
                contentDescription = null,
            )
        },
        title = { Text(stringResource(R.string.legacy_migration_title)) },
        text = {
            Text(
                when (state) {
                    is LegacyMigrationDialogState.Uninstalled ->
                        stringResource(R.string.legacy_migration_uninstalled_message)
                    is LegacyMigrationDialogState.Failed ->
                        stringResource(R.string.legacy_migration_failed_message, state.error)
                }
            )
        },
        confirmButton = {
            when (state) {
                is LegacyMigrationDialogState.Uninstalled -> {
                    Button(onClick = onAcknowledge) {
                        Text(stringResource(R.string.legacy_migration_acknowledge))
                    }
                }
                is LegacyMigrationDialogState.Failed -> {
                    Button(
                        enabled = !state.retrying,
                        onClick = onRetryUninstall,
                    ) {
                        Text(
                            stringResource(
                                if (state.retrying) {
                                    R.string.legacy_migration_retrying
                                } else {
                                    R.string.legacy_migration_retry_uninstall
                                }
                            )
                        )
                    }
                }
            }
        },
        dismissButton = if (state is LegacyMigrationDialogState.Failed) {
            {
                TextButton(
                    enabled = !state.retrying,
                    onClick = onDismissFailed,
                ) {
                    Text(stringResource(R.string.close))
                }
            }
        } else {
            null
        },
    )
}
