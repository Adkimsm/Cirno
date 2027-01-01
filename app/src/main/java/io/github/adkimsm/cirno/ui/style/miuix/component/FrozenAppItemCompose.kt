package io.github.adkimsm.cirno.ui.style.miuix.component

import androidx.compose.foundation.Image
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.accompanist.drawablepainter.rememberDrawablePainter
import io.github.adkimsm.cirno.R
import io.github.adkimsm.cirno.entity.AppItem
import io.github.adkimsm.cirno.ui.core.feature.FROZEN_TYPE_SYSTEM_NOT_FLAGGED
import io.github.adkimsm.cirno.ui.core.feature.formatMonitorMemoryKb
import io.github.adkimsm.cirno.ui.core.feature.handleMonitorItemClick
import io.github.adkimsm.cirno.ui.core.utils.AppContext
import io.github.adkimsm.cirno.ui.core.utils.rememberAppListIcon
import top.yukonga.miuix.kmp.basic.DropdownImpl
import top.yukonga.miuix.kmp.basic.ListPopupColumn
import top.yukonga.miuix.kmp.basic.ListPopupDefaults
import top.yukonga.miuix.kmp.basic.PopupPositionProvider
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.LocalDismissState
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.window.WindowListPopup
import java.util.Locale

@Composable
fun FrozenAppItemCompose(
    app: AppItem,
    onViewProcesses: () -> Unit = {},
) {
    val icon = rememberAppListIcon(app)
    val systemNotFlaggedText = stringResource(R.string.system_not_flagged_but_frozen)
    val networkSpeedFailedText = stringResource(R.string.network_speed_failed)
    val scope = rememberCoroutineScope()
    val subtitleColor = MiuixTheme.colorScheme.onSurfaceVariantSummary
    val showMenu = remember { mutableStateOf(false) }
    val hapticFeedback = LocalHapticFeedback.current

    val subtitleText = buildAnnotatedString {
        withStyle(SpanStyle(color = subtitleColor)) {
            append(app.applicationProcessCount.toString() + stringResource(R.string.process))
            if (app.frozenProcessCount > 0) {
                append(" " + app.frozenProcessCount.toString() + stringResource(R.string.is_frozen) + "  ")
                withStyle(SpanStyle(color = Color(0xFFFF8C00))) {
                    append("V2")
                }
            }
        }
        if (app.frozenType == FROZEN_TYPE_SYSTEM_NOT_FLAGGED) {
            append(" ")
            withStyle(SpanStyle(color = Color(0xFFD13636))) {
                append(stringResource(R.string.frozen_wrong))
            }
        }
    }

    CustomBasicComponent(
        title = app.appName,
        subtitleAnnotated = subtitleText,
        rightText = String.format(Locale.ROOT, "%.2f%%", app.cpuUsage),
        rightTextColor = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        leftAction = {
            Box(modifier = Modifier.size(64.dp).padding(end = 16.dp)) {
                Image(
                    painter = rememberDrawablePainter(drawable = icon),
                    contentDescription = app.appName,
                    modifier = Modifier.size(64.dp),
                )
            }
        },
        rightActions = {
            Text(
                text = formatMonitorMemoryKb(app.rss),
                fontSize = 14.sp,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
        },
        modifier = Modifier.combinedClickable(
            onLongClick = { showMenu.value = true },
            onClick = {
                handleMonitorItemClick(
                    app = app,
                    scope = scope,
                    systemNotFlaggedText = systemNotFlaggedText,
                    networkSpeedFailedText = networkSpeedFailedText,
                    frozenText = null,
                    showMessage = AppContext::showToast,
                )
            },
        ),
        insideMargin = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
    )

    WindowListPopup(
        show = showMenu.value,
        popupPositionProvider = ListPopupDefaults.ContextMenuPositionProvider,
        alignment = PopupPositionProvider.Align.TopStart,
        onDismissRequest = { showMenu.value = false },
    ) {
        val dismissState = LocalDismissState.current
        val actions: List<Pair<String, () -> Unit>> = listOf(
            stringResource(R.string.monitor_action_edit_config) to { AppContext.enterAppPage(app) },
            stringResource(R.string.monitor_action_view_processes) to onViewProcesses,
        )
        ListPopupColumn {
            actions.forEachIndexed { index, action ->
                key(index) {
                    DropdownImpl(
                        text = action.first,
                        optionSize = actions.size,
                        isSelected = false,
                        onSelectedIndexChange = {
                            hapticFeedback.performHapticFeedback(HapticFeedbackType.Confirm)
                            action.second()
                            dismissState?.invoke()
                        },
                        index = index,
                    )
                }
            }
        }
    }
}
