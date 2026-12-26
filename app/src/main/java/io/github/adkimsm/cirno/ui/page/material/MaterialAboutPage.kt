package io.github.adkimsm.cirno.ui.page.material

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Forum
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Storefront
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.adkimsm.cirno.BuildConfig
import io.github.adkimsm.cirno.R
import io.github.adkimsm.cirno.ui.app.LocalNavigator
import io.github.adkimsm.cirno.ui.dialog.openDocsUrl

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun MaterialAboutPage(
    padding: PaddingValues,
) {
    val navigator = LocalNavigator.current
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current

    val docsLabel = stringResource(R.string.about_docs)
    val qqGroupLabel = stringResource(R.string.about_qq_group)
    val telegramLabel = stringResource(R.string.about_telegram_channel)
    val coolapkLabel = stringResource(R.string.about_coolapk)
    val githubLabel = stringResource(R.string.about_github_source)
    val originalProjectLabel = stringResource(R.string.about_original_project)

    MaterialPageScaffold(
        title = stringResource(R.string.about),
        padding = padding,
        navigationIcon = {
            IconButton(onClick = { navigator.pop() }) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = stringResource(R.string.back),
                )
            }
        },
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        item(key = "brand_hero") {
            MaterialSurfaceCard(
                shape = MaterialTheme.shapes.extraLarge,
                contentPadding = PaddingValues(horizontal = 24.dp, vertical = 28.dp),
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(
                        modifier = Modifier
                            .size(104.dp)
                            .clip(MaterialShapes.Cookie9Sided.toShape())
                            .background(MaterialTheme.colorScheme.primaryContainer),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.moon),
                            contentDescription = null,
                            modifier = Modifier.size(52.dp),
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                    }
                    Spacer(modifier = Modifier.height(16.dp))
                    Text(
                        text = stringResource(R.string.app_name),
                        style = MaterialTheme.typography.headlineMediumEmphasized,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    MaterialTonalPill(
                        text = "v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}-${BuildConfig.BUILD_TIME})",
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    Text(
                        text = stringResource(R.string.app_description),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }

        item(key = "links") {
            MaterialSettingsSection {
                MaterialActionItem(
                    icon = Icons.AutoMirrored.Rounded.MenuBook,
                    title = docsLabel,
                    trailingIcon = Icons.AutoMirrored.Rounded.OpenInNew,
                    onClick = { openDocsUrl(context, uriHandler) },
                )
                MaterialActionItem(
                    icon = Icons.Rounded.Forum,
                    title = qqGroupLabel,
                    trailingIcon = Icons.AutoMirrored.Rounded.OpenInNew,
                    onClick = { uriHandler.openUri("https://qm.qq.com/q/jPqwiLpHs6") },
                )
                MaterialActionItem(
                    icon = Icons.AutoMirrored.Rounded.Send,
                    title = telegramLabel,
                    trailingIcon = Icons.AutoMirrored.Rounded.OpenInNew,
                    onClick = { uriHandler.openUri("https://t.me/cirnoadk") },
                )
                MaterialActionItem(
                    icon = Icons.Rounded.Storefront,
                    title = coolapkLabel,
                    trailingIcon = Icons.AutoMirrored.Rounded.OpenInNew,
                    onClick = { uriHandler.openUri("https://www.coolapk.com/u/31449483") },
                )
                MaterialActionItem(
                    icon = Icons.Rounded.Code,
                    title = githubLabel,
                    trailingIcon = Icons.AutoMirrored.Rounded.OpenInNew,
                    onClick = { uriHandler.openUri("https://github.com/Adkimsm/Cirno") },
                )
                MaterialActionItem(
                    icon = Icons.Rounded.Info,
                    title = originalProjectLabel,
                    trailingIcon = Icons.AutoMirrored.Rounded.OpenInNew,
                    onClick = { uriHandler.openUri("https://github.com/Freezer-Team/Cirno") },
                )
            }
        }
    }
}
