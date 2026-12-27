package io.github.adkimsm.cirno.ui.style.miuix.dialog

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import io.github.adkimsm.cirno.R
import io.github.adkimsm.cirno.configs.checkers.AppConfigs
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.window.WindowDialog

@Composable
internal fun MiuixBackgroundOomAdjDialog(
    initialAdj: Int,
    onDismissRequest: () -> Unit,
    onConfirm: (Int) -> Unit,
) {
    var input by remember(initialAdj) {
        mutableStateOf(if (AppConfigs.isValidBackgroundOomAdj(initialAdj)) initialAdj.toString() else "")
    }
    val adj = input.toIntOrNull()
    val valid = adj != null && AppConfigs.isValidBackgroundOomAdj(adj)

    WindowDialog(
        title = stringResource(R.string.background_oom_level_custom),
        summary = stringResource(R.string.background_oom_level_custom_range),
        show = true,
        onDismissRequest = onDismissRequest,
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            TextField(
                value = input,
                onValueChange = { value -> input = value.filter { it.isDigit() }.take(3) },
                modifier = Modifier.fillMaxWidth(),
                label = stringResource(R.string.background_oom_level_custom_hint),
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            )
            if (input.isNotEmpty() && !valid) {
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = stringResource(R.string.background_oom_level_custom_range),
                    fontSize = MiuixTheme.textStyles.body2.fontSize,
                    color = MiuixTheme.colorScheme.error,
                )
            }
            Spacer(modifier = Modifier.height(16.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                TextButton(
                    modifier = Modifier.weight(1f),
                    text = stringResource(R.string.cancel),
                    onClick = onDismissRequest,
                )
                TextButton(
                    modifier = Modifier.weight(1f),
                    text = stringResource(R.string.ok),
                    enabled = valid,
                    colors = ButtonDefaults.textButtonColorsPrimary(),
                    onClick = {
                        if (adj != null) {
                            onConfirm(adj)
                        }
                    },
                )
            }
        }
    }
}
