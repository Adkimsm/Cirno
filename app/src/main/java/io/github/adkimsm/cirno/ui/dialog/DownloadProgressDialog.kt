package io.github.adkimsm.cirno.ui.dialog

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.adkimsm.cirno.R
import io.github.adkimsm.cirno.ui.app.LocalUiStyle
import io.github.adkimsm.cirno.ui.app.UI_STYLE_MATERIAL
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator as MiuixLinearProgressIndicator
import top.yukonga.miuix.kmp.overlay.OverlayDialog

@Composable
fun DownloadProgressDialog(
    show: Boolean,
    progress: Int
) {
    if (!show) return

    if (LocalUiStyle.current == UI_STYLE_MATERIAL) {
        MaterialDownloadProgressDialog(progress)
    } else {
        MiuixDownloadProgressDialog(progress)
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun MaterialDownloadProgressDialog(progress: Int) {
    androidx.compose.material3.AlertDialog(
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
private fun MiuixDownloadProgressDialog(progress: Int) {
    OverlayDialog(
        title = stringResource(R.string.downloading),
        summary = stringResource(R.string.download_progress, progress),
        show = true,
        onDismissRequest = {}
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
                .padding(bottom = 24.dp)
        ) {
            MiuixLinearProgressIndicator(
                progress = progress / 100f,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}
