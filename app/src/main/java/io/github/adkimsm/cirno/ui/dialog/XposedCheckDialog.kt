package io.github.adkimsm.cirno.ui.dialog

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import io.github.adkimsm.cirno.R
import io.github.adkimsm.cirno.ui.app.AppTheme
import io.github.adkimsm.cirno.ui.app.LocalUiStyle
import io.github.adkimsm.cirno.ui.app.UI_STYLE_MATERIAL
import io.github.adkimsm.cirno.ui.app.UI_STYLE_MIUIX
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.TextButton as MiuixTextButton
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import kotlin.system.exitProcess

@Composable
fun XposedCheckDialog(message: MutableState<String?>) {
    if (message.value == null) {
        return
    }

    if (LocalUiStyle.current == UI_STYLE_MATERIAL) {
        MaterialXposedCheckDialog(message)
    } else {
        AppTheme(uiStyle = UI_STYLE_MIUIX, smoothRounding = false) {
            MiuixXposedCheckDialog(message)
        }
    }
}

@Composable
private fun MaterialXposedCheckDialog(message: MutableState<String?>) {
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
private fun MiuixXposedCheckDialog(message: MutableState<String?>) {
    OverlayDialog(
        title = stringResource(R.string.warning),
        summary = message.value.orEmpty(),
        show = message.value != null,
        onDismissRequest = {
            message.value = null
            exitProcess(0)
        },
    ) {
        MiuixTextButton(
            modifier = Modifier.fillMaxWidth(),
                text = stringResource(R.string.ok),
                colors = ButtonDefaults.textButtonColorsPrimary(),
                onClick = {
                    message.value = null
                    exitProcess(0)
                }
            )
    }
}
