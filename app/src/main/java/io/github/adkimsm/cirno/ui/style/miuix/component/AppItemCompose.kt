package io.github.adkimsm.cirno.ui.style.miuix.component

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.accompanist.drawablepainter.rememberDrawablePainter
import io.github.adkimsm.cirno.R
import io.github.adkimsm.cirno.entity.AppItem
import io.github.adkimsm.cirno.ui.core.feature.AppBadgeTone
import io.github.adkimsm.cirno.ui.core.feature.hasPrimaryAppBadgeConfig
import io.github.adkimsm.cirno.ui.core.feature.label
import io.github.adkimsm.cirno.ui.core.feature.resolveAppPrimaryBadge
import io.github.adkimsm.cirno.ui.core.style.isInDarkTheme
import io.github.adkimsm.cirno.ui.core.utils.AppContext
import io.github.adkimsm.cirno.ui.core.utils.rememberAppListIcon
import top.yukonga.miuix.kmp.basic.Text

@Composable
fun AppItemCompose(
    app: AppItem,
) {
    val icon = rememberAppListIcon(app)
    val hasPrimaryBadge = app.hasPrimaryAppBadgeConfig()
    val badge = resolveAppPrimaryBadge(app, includeBackgroundLevelFallback = false)
    val configured = badge != null
    val subtitleColor = Color(60, 179, 113)
    val subtitle = if (configured) {
        when {
            app.backgroundLevel == 1 -> stringResource(R.string.direct_app)
            app.backgroundLevel == 2 -> stringResource(R.string.foreground_service)
            app.idle && hasPrimaryBadge -> stringResource(R.string.battery_opt_exempt)
            else -> null
        }
    } else null

    CustomBasicComponent(
        title = app.appName,
        subtitle = subtitle,
        subtitleMaxLines = 1,
        subtitleOverflow = TextOverflow.Ellipsis,
        subtitleColor = subtitleColor,
        summary = app.packageName + if (app.userId != 0) "#" + app.userId else "",
        leftAction = {
            Image(
                painter = rememberDrawablePainter(drawable = icon),
                contentDescription = app.appName,
                modifier = Modifier.size(58.dp).padding(end = 16.dp),
            )
        },
        rightActions = {
            if (badge != null) {
                val isDark = isInDarkTheme()
                StatusTag(
                    label = badge.label(),
                    backgroundColor = when (badge.tone) {
                        AppBadgeTone.Danger -> Color(0xFFD13636)
                        AppBadgeTone.Whitelist -> if (isDark) Color.White else Color.Black
                        AppBadgeTone.Accent, AppBadgeTone.Secondary -> Color(60, 179, 113)
                    },
                    contentColor = if (badge.tone == AppBadgeTone.Whitelist && isDark) Color.Black else Color.White,
                )
            }
        },
        onClick = { AppContext.enterAppPage(app) },
        insideMargin = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
    )
}

@Composable
fun StatusTag(
    label: String,
    backgroundColor: Color,
    contentColor: Color,
) {
    Box(
        modifier = Modifier.background(
            color = backgroundColor,
            shape = RoundedCornerShape(6.dp),
        ),
    ) {
        Text(
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
            text = label,
            color = contentColor,
            fontSize = 9.sp,
            fontWeight = FontWeight(750),
            maxLines = 1,
            softWrap = false,
        )
    }
}
