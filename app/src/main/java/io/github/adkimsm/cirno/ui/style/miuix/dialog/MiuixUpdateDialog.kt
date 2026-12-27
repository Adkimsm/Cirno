package io.github.adkimsm.cirno.ui.style.miuix.dialog

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.dp
import io.github.adkimsm.cirno.R
import io.github.adkimsm.cirno.ui.core.dialog.DownloadProgressDialog
import io.github.adkimsm.cirno.ui.core.feature.rememberUpdateDownloadState
import io.github.adkimsm.cirno.ui.core.utils.UpdateResult
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Checkbox
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun MiuixUpdateDialog(
    show: Boolean,
    updateResult: UpdateResult,
    onDismissRequest: () -> Unit,
) {
    val state = rememberUpdateDownloadState(
        updateResult = updateResult,
        onDismissRequest = onDismissRequest,
    )

    DownloadProgressDialog(
        show = state.showDownloadDialog,
        progress = state.downloadProgress,
    )

    OverlayDialog(
        title = stringResource(R.string.update_available),
        summary = stringResource(R.string.update_new_version, updateResult.versionName),
        show = show,
        onDismissRequest = { state.dismissWithoutSkip() },
    ) {
        Column {
            if (!updateResult.changelog.isNullOrBlank()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp)
                        .padding(bottom = 8.dp),
                ) {
                    Text(
                        text = stringResource(R.string.update_changelog),
                        fontSize = MiuixTheme.textStyles.body2.fontSize,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        modifier = Modifier.padding(bottom = 4.dp),
                    )
                    Text(
                        text = updateResult.changelog,
                        fontSize = MiuixTheme.textStyles.body2.fontSize,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { state.toggleDontRemind() }
                    .padding(horizontal = 24.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Checkbox(
                    state = if (state.dontRemind) ToggleableState.On else ToggleableState.Off,
                    onClick = { state.toggleDontRemind() },
                )
                Text(
                    text = stringResource(R.string.update_dont_remind),
                    fontSize = MiuixTheme.textStyles.body2.fontSize,
                    color = MiuixTheme.colorScheme.onSurface,
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                TextButton(
                    modifier = Modifier.weight(1f),
                    text = stringResource(R.string.update_later),
                    onClick = { state.dismissLater() },
                )
                TextButton(
                    modifier = Modifier.weight(1f),
                    text = stringResource(R.string.update_now),
                    colors = ButtonDefaults.textButtonColorsPrimary(),
                    onClick = { state.startDownloadAndInstall() },
                )
            }
        }
    }
}
