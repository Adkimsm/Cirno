package io.github.adkimsm.cirno.ui.dialog

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import io.github.adkimsm.cirno.R
import io.github.adkimsm.cirno.ui.app.LocalUiStyle
import io.github.adkimsm.cirno.ui.app.UI_STYLE_MATERIAL
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.TextButton as MiuixTextButton
import top.yukonga.miuix.kmp.window.WindowDialog

sealed interface LegacyMigrationDialogState {
    data object Uninstalled : LegacyMigrationDialogState
    data class Failed(
        val error: String,
        val retrying: Boolean = false,
    ) : LegacyMigrationDialogState
}

@Composable
fun LegacyPackageMigrationDialog(
    state: LegacyMigrationDialogState?,
    onAcknowledge: () -> Unit,
    onRetryUninstall: () -> Unit,
    onDismissFailed: () -> Unit,
) {
    if (state == null) return

    if (LocalUiStyle.current == UI_STYLE_MATERIAL) {
        MaterialLegacyPackageMigrationDialog(
            state = state,
            onAcknowledge = onAcknowledge,
            onRetryUninstall = onRetryUninstall,
            onDismissFailed = onDismissFailed,
        )
    } else {
        MiuixLegacyPackageMigrationDialog(
            state = state,
            onAcknowledge = onAcknowledge,
            onRetryUninstall = onRetryUninstall,
            onDismissFailed = onDismissFailed,
        )
    }
}

@Composable
private fun MaterialLegacyPackageMigrationDialog(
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

@Composable
private fun MiuixLegacyPackageMigrationDialog(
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
                MiuixTextButton(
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
                    MiuixTextButton(
                        modifier = Modifier.weight(1f),
                        text = stringResource(R.string.close),
                        enabled = !state.retrying,
                        onClick = onDismissFailed,
                    )
                    MiuixTextButton(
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
