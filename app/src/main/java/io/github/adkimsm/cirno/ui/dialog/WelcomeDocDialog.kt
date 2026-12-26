package io.github.adkimsm.cirno.ui.dialog

import android.content.Context
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.window.DialogProperties
import io.github.adkimsm.cirno.R
import io.github.adkimsm.cirno.ui.app.LocalUiStyle
import io.github.adkimsm.cirno.ui.app.UI_STYLE_MATERIAL
import io.github.adkimsm.cirno.ui.utils.AppContext
import io.github.adkimsm.cirno.ui.utils.UiPrefs
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.TextButton as MiuixTextButton
import top.yukonga.miuix.kmp.window.WindowDialog

fun openDocsUrl(context: Context, uriHandler: UriHandler): Boolean {
    val opened = UiPrefs.openWelcomeDoc(
        openUri = uriHandler::openUri,
        markOpened = { UiPrefs.setWelcomeDocOpened(context, true) },
    )
    if (!opened) {
        AppContext.showToast(context.getString(R.string.welcome_doc_open_failed, UiPrefs.DOCS_URL))
    }
    return opened
}

@Composable
fun WelcomeDocDialog(
    show: Boolean,
    onOpenDoc: () -> Unit,
) {
    if (!show) return

    if (LocalUiStyle.current == UI_STYLE_MATERIAL) {
        MaterialWelcomeDocDialog(onOpenDoc = onOpenDoc)
    } else {
        MiuixWelcomeDocDialog(onOpenDoc = onOpenDoc)
    }
}

@Composable
private fun MaterialWelcomeDocDialog(
    onOpenDoc: () -> Unit,
) {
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

@Composable
private fun MiuixWelcomeDocDialog(
    onOpenDoc: () -> Unit,
) {
    WindowDialog(
        title = stringResource(R.string.welcome_doc_title),
        summary = stringResource(R.string.welcome_doc_message),
        show = true,
        onDismissRequest = {},
    ) {
        MiuixTextButton(
            modifier = Modifier.fillMaxWidth(),
            text = stringResource(R.string.welcome_doc_open),
            colors = ButtonDefaults.textButtonColorsPrimary(),
            onClick = onOpenDoc,
        )
    }
}
