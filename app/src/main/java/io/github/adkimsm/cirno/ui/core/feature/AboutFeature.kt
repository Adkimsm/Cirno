package io.github.adkimsm.cirno.ui.core.feature

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.ui.platform.UriHandler
import io.github.adkimsm.cirno.BuildConfig
import io.github.adkimsm.cirno.R
import io.github.adkimsm.cirno.ui.core.dialog.openDocsUrl

enum class AboutLinkKind {
    Docs,
    QqGroup,
    TelegramChannel,
    Coolapk,
    GithubSource,
    OriginalProject,
}

data class AboutLinkItem(
    val kind: AboutLinkKind,
    @param:StringRes val labelRes: Int,
    val url: String?,
) {
    fun open(context: Context, uriHandler: UriHandler) {
        if (kind == AboutLinkKind.Docs || url == null) {
            openDocsUrl(context, uriHandler)
        } else {
            uriHandler.openUri(url)
        }
    }
}

object AboutLinks {
    val all: List<AboutLinkItem> = listOf(
        AboutLinkItem(AboutLinkKind.Docs, R.string.about_docs, null),
        AboutLinkItem(AboutLinkKind.QqGroup, R.string.about_qq_group, "https://qm.qq.com/q/jPqwiLpHs6"),
        AboutLinkItem(AboutLinkKind.TelegramChannel, R.string.about_telegram_channel, "https://t.me/cirnoadk"),
        AboutLinkItem(AboutLinkKind.Coolapk, R.string.about_coolapk, "https://www.coolapk.com/u/31449483"),
        AboutLinkItem(AboutLinkKind.GithubSource, R.string.about_github_source, "https://github.com/Adkimsm/Cirno"),
        AboutLinkItem(AboutLinkKind.OriginalProject, R.string.about_original_project, "https://github.com/Freezer-Team/Cirno"),
    )

    fun versionBadge(): String =
        "v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}-${BuildConfig.BUILD_TIME})"

    fun miuixVersionText(): String =
        "${BuildConfig.VERSION_NAME}.${BuildConfig.VERSION_CODE}." +
            if (BuildConfig.BUILD_TYPE == "debug" || BuildConfig.DEBUG) "1" else "0"
}
