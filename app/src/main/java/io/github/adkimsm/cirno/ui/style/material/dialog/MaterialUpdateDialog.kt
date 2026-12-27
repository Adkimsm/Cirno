package io.github.adkimsm.cirno.ui.style.material.dialog

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import io.github.adkimsm.cirno.R
import io.github.adkimsm.cirno.ui.core.dialog.DownloadProgressDialog
import io.github.adkimsm.cirno.ui.core.feature.rememberUpdateDownloadState
import io.github.adkimsm.cirno.ui.core.utils.UpdateResult

@Composable
internal fun MaterialUpdateDialog(
    show: Boolean,
    updateResult: UpdateResult,
    onDismissRequest: () -> Unit,
) {
    if (!show) return

    val state = rememberUpdateDownloadState(
        updateResult = updateResult,
        onDismissRequest = onDismissRequest,
    )

    DownloadProgressDialog(
        show = state.showDownloadDialog,
        progress = state.downloadProgress,
    )

    AlertDialog(
        onDismissRequest = { state.dismissWithoutSkip() },
        icon = { Icon(imageVector = Icons.Rounded.SystemUpdate, contentDescription = null) },
        title = { Text(text = stringResource(R.string.update_available)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = stringResource(R.string.update_new_version, updateResult.versionName),
                    style = MaterialTheme.typography.titleSmall,
                )
                if (!updateResult.changelog.isNullOrBlank()) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = stringResource(R.string.update_changelog),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Text(
                            text = updateResult.changelog,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(MaterialTheme.shapes.small)
                        .toggleable(
                            value = state.dontRemind,
                            onValueChange = { state.toggleDontRemind(it) },
                            role = Role.Checkbox,
                        )
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Checkbox(
                        checked = state.dontRemind,
                        onCheckedChange = null,
                    )
                    Text(
                        text = stringResource(R.string.update_dont_remind),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
        },
        confirmButton = {
            Button(onClick = { state.startDownloadAndInstall() }) {
                Text(text = stringResource(R.string.update_now))
            }
        },
        dismissButton = {
            TextButton(onClick = { state.dismissLater() }) {
                Text(text = stringResource(R.string.update_later))
            }
        },
    )
}
