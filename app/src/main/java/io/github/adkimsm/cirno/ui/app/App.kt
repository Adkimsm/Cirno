package io.github.adkimsm.cirno.ui.app

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.adkimsm.cirno.R
import io.github.adkimsm.cirno.ui.core.dialog.LegacyMigrationDialogState
import io.github.adkimsm.cirno.ui.core.dialog.LegacyPackageMigrationDialog
import io.github.adkimsm.cirno.ui.core.dialog.RootDialog
import io.github.adkimsm.cirno.ui.core.dialog.WelcomeDocDialog
import io.github.adkimsm.cirno.ui.core.dialog.XposedCheckDialog
import io.github.adkimsm.cirno.ui.core.dialog.openDocsUrl
import io.github.adkimsm.cirno.ui.core.style.AppTheme
import io.github.adkimsm.cirno.ui.core.style.LocalAppState
import io.github.adkimsm.cirno.ui.core.style.LocalUiStyleKit
import io.github.adkimsm.cirno.ui.core.style.LocalUpdateAppState
import io.github.adkimsm.cirno.ui.core.style.keyColorFor
import io.github.adkimsm.cirno.ui.core.utils.LegacyPackageMigration
import io.github.adkimsm.cirno.ui.core.utils.RootConfigRepository
import io.github.adkimsm.cirno.ui.core.utils.UiPrefs
import io.github.adkimsm.cirno.ui.core.utils.XposedServiceStatus
import io.github.adkimsm.cirno.ui.core.viewmodel.AppUiStateViewModel
import io.github.adkimsm.cirno.utils.EnvUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun App(
    active: Boolean,
    padding: PaddingValues = PaddingValues(0.dp),
    appUiStateViewModel: AppUiStateViewModel,
) {
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    val coroutineScope = rememberCoroutineScope()
    val appState by appUiStateViewModel.state.collectAsStateWithLifecycle()
    val xposedServiceState by remember { derivedStateOf { XposedServiceStatus.state.value } }
    val showRootDialog = rememberSaveable { mutableStateOf(false) }
    val xposedCheckMessage = rememberSaveable { mutableStateOf<String?>(null) }
    val legacyMigrationState = remember { mutableStateOf<LegacyMigrationDialogState?>(null) }
    val legacyMigrationDismissed = rememberSaveable { mutableStateOf(false) }
    val showWelcomeDocDialog = rememberSaveable { mutableStateOf(false) }
    val welcomeDocDismissedThisSession = rememberSaveable { mutableStateOf(false) }

    val xposedCheckFailureMessage = when {
        xposedServiceState.active && !xposedServiceState.supportsXposedApi -> stringResource(R.string.xposed_api_unsupported)
        else -> null
    }

    LaunchedEffect(xposedCheckFailureMessage) {
        if (xposedCheckFailureMessage != null) {
            xposedCheckMessage.value = xposedCheckFailureMessage
        }
    }

    LaunchedEffect(Unit) {
        appUiStateViewModel.loadFromUiPrefs(context)
        val hasRoot = withContext(Dispatchers.IO) { EnvUtils.checkRoot() }
        if (!hasRoot) {
            showRootDialog.value = true
            return@LaunchedEffect
        }
        withContext(Dispatchers.IO) {
            RootConfigRepository.ensureLoadedIntoMemory()
        }
        val migrationOutcome = withContext(Dispatchers.IO) {
            if (legacyMigrationDismissed.value) {
                LegacyPackageMigration.Outcome.None
            } else {
                LegacyPackageMigration.runIfNeeded(context)
            }
        }
        legacyMigrationState.value = when (migrationOutcome) {
            is LegacyPackageMigration.Outcome.None -> null
            is LegacyPackageMigration.Outcome.Uninstalled -> LegacyMigrationDialogState.Uninstalled
            is LegacyPackageMigration.Outcome.Failed -> LegacyMigrationDialogState.Failed(migrationOutcome.error)
        }
        if (UiPrefs.shouldPromptWelcomeDoc(
                hasRoot = true,
                dismissedThisSession = welcomeDocDismissedThisSession.value,
                hasOpenedDoc = UiPrefs.hasOpenedWelcomeDoc(context),
            )
        ) {
            showWelcomeDocDialog.value = true
        }
    }

    val styleKit = StyleRegistry.kitFor(appState.uiStyle)

    AppTheme(
        styleKit = styleKit,
        colorMode = appState.colorMode,
        keyColor = keyColorFor(appState.themeKeyColor),
        paletteStyle = appState.themePaletteStyle,
        colorSpec = appState.themeColorSpec,
        smoothRounding = false,
    ) {
        CompositionLocalProvider(
            LocalAppState provides appState,
            LocalUpdateAppState provides appUiStateViewModel::update,
        ) {
            val currentStyleKit = LocalUiStyleKit.current
            Box(modifier = Modifier.fillMaxSize()) {
                key(appState.uiStyle) {
                    currentStyleKit.MainShell(active = active, padding = padding)
                }
                RootDialog(showDialog = showRootDialog)
                LegacyPackageMigrationDialog(
                    state = legacyMigrationState.value,
                    onAcknowledge = {
                        LegacyPackageMigration.acknowledgeNotice(context)
                        legacyMigrationState.value = null
                    },
                    onRetryUninstall = {
                        val current = legacyMigrationState.value as? LegacyMigrationDialogState.Failed
                            ?: return@LegacyPackageMigrationDialog
                        if (current.retrying) return@LegacyPackageMigrationDialog
                        legacyMigrationState.value = current.copy(retrying = true)
                        coroutineScope.launch {
                            val outcome = withContext(Dispatchers.IO) {
                                LegacyPackageMigration.retryUninstall(context)
                            }
                            legacyMigrationState.value = when (outcome) {
                                is LegacyPackageMigration.Outcome.None -> null
                                is LegacyPackageMigration.Outcome.Uninstalled -> LegacyMigrationDialogState.Uninstalled
                                is LegacyPackageMigration.Outcome.Failed -> LegacyMigrationDialogState.Failed(outcome.error)
                            }
                        }
                    },
                    onDismissFailed = {
                        legacyMigrationDismissed.value = true
                        legacyMigrationState.value = null
                    },
                )
                XposedCheckDialog(xposedCheckMessage)
                WelcomeDocDialog(
                    show = UiPrefs.shouldShowWelcomeDocDialog(
                        pending = showWelcomeDocDialog.value,
                        hasMigrationDialog = legacyMigrationState.value != null,
                        hasXposedCheckDialog = xposedCheckMessage.value != null,
                    ),
                    onOpenDoc = {
                        openDocsUrl(context, uriHandler)
                        welcomeDocDismissedThisSession.value = true
                        showWelcomeDocDialog.value = false
                    },
                )
            }
        }
    }
}
