package io.github.adkimsm.cirno.ui.style.miuix.dialog

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.adkimsm.cirno.R
import io.github.adkimsm.cirno.entity.AppItem
import io.github.adkimsm.cirno.ui.core.dialog.processDetailText
import io.github.adkimsm.cirno.ui.core.dialog.rememberRunningProcesses
import io.github.adkimsm.cirno.ui.core.utils.RunningProcessItem
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.InfiniteProgressIndicator
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import top.yukonga.miuix.kmp.theme.MiuixTheme

private val FrozenAccent = Color(0xFFFF8C00)

@Composable
internal fun MiuixRunningProcessDialog(
    app: AppItem,
    onDismissFinished: () -> Unit,
) {
    val state = rememberRunningProcesses(app)
    var show by remember { mutableStateOf(true) }

    OverlayDialog(
        show = show,
        title = app.appName,
        onDismissRequest = { show = false },
        onDismissFinished = onDismissFinished,
        content = {
            val snapshot = state.snapshot
            val processes = snapshot?.processes.orEmpty()

            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp)
                        .padding(bottom = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = stringResource(R.string.running_process_uid, snapshot?.uid ?: -1),
                        fontSize = MiuixTheme.textStyles.body2.fontSize,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                    Text(
                        text = stringResource(
                            R.string.running_process_summary,
                            processes.size,
                            processes.count { it.frozen },
                        ),
                        fontSize = MiuixTheme.textStyles.body2.fontSize,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 320.dp)
                        .padding(horizontal = 24.dp),
                ) {
                    when {
                        !state.loaded -> Box(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 32.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            InfiniteProgressIndicator()
                        }

                        processes.isEmpty() -> Box(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 32.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = stringResource(
                                    if (state.failed) R.string.running_process_load_failed
                                    else R.string.running_process_empty
                                ),
                                fontSize = MiuixTheme.textStyles.body2.fontSize,
                                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            )
                        }

                        else -> Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                            processes.forEach { process ->
                                key(process.pid) {
                                    MiuixProcessRow(process)
                                }
                            }
                        }
                    }
                }

                TextButton(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 12.dp),
                    text = stringResource(R.string.close),
                    colors = ButtonDefaults.textButtonColorsPrimary(),
                    onClick = { show = false },
                )
            }
        },
    )
}

@Composable
private fun MiuixProcessRow(process: RunningProcessItem) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                text = process.name,
                style = MiuixTheme.textStyles.title4,
                maxLines = 1,
                softWrap = false,
            )
            Text(
                text = processDetailText(process),
                fontSize = MiuixTheme.textStyles.body2.fontSize,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(
            modifier = Modifier.padding(start = 12.dp),
            text = stringResource(
                if (process.frozen) R.string.running_process_state_frozen
                else R.string.running_process_state_running
            ),
            fontSize = MiuixTheme.textStyles.body2.fontSize,
            color = if (process.frozen) FrozenAccent else MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
    }
}
