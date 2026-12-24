package io.github.adkimsm.cirno.ui.app

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import io.github.adkimsm.cirno.R
import io.github.adkimsm.cirno.ui.dialog.AddOnInstallDialog
import io.github.adkimsm.cirno.ui.dialog.LegacyMigrationDialogState
import io.github.adkimsm.cirno.ui.dialog.LegacyPackageMigrationDialog
import io.github.adkimsm.cirno.ui.dialog.XposedCheckDialog
import io.github.adkimsm.cirno.ui.utils.AddOnStatusRepository
import io.github.adkimsm.cirno.ui.utils.LegacyPackageMigration
import io.github.adkimsm.cirno.ui.utils.XposedServiceStatus
import io.github.adkimsm.cirno.ui.viewModel.AppUiStateViewModel
import io.github.adkimsm.cirno.utils.EnvUtils

@Composable
fun App(
    active: Boolean,
    padding: PaddingValues = PaddingValues(0.dp),
    appUiStateViewModel: AppUiStateViewModel,
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val appState by appUiStateViewModel.state.collectAsStateWithLifecycle()
    val xposedServiceState by derivedStateOf { XposedServiceStatus.state.value }
    val xposedCheckMessage = rememberSaveable { mutableStateOf<String?>(null) }
    val addOnDialogStatus = rememberSaveable { mutableStateOf<String?>(null) }
    val addOnDialogHandled = rememberSaveable { mutableStateOf(false) }
    val legacyMigrationState = remember { mutableStateOf<LegacyMigrationDialogState?>(null) }
    val legacyMigrationDismissed = rememberSaveable { mutableStateOf(false) }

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
        val (migrationOutcome, addOnStatus) = withContext(Dispatchers.IO) {
            if (!EnvUtils.checkRoot()) {
                LegacyPackageMigration.Outcome.None to AddOnStatusRepository.Status.UNKNOWN
            } else {
                val migration = if (legacyMigrationDismissed.value) {
                    LegacyPackageMigration.Outcome.None
                } else {
                    LegacyPackageMigration.runIfNeeded(context)
                }
                val status = if (addOnDialogHandled.value) {
                    AddOnStatusRepository.Status.UNKNOWN
                } else {
                    AddOnStatusRepository.getStatus()
                }
                migration to status
            }
        }
        legacyMigrationState.value = when (migrationOutcome) {
            is LegacyPackageMigration.Outcome.None -> null
            is LegacyPackageMigration.Outcome.Uninstalled -> LegacyMigrationDialogState.Uninstalled
            is LegacyPackageMigration.Outcome.Failed -> LegacyMigrationDialogState.Failed(migrationOutcome.error)
        }
        if (!addOnDialogHandled.value) {
            if (addOnStatus == AddOnStatusRepository.Status.NOT_INSTALLED ||
                addOnStatus == AddOnStatusRepository.Status.DISABLED
            ) {
                addOnDialogStatus.value = addOnStatus.name
            } else {
                addOnDialogHandled.value = true
            }
        }
    }

    AppTheme(
        uiStyle = appState.uiStyle,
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
            Box(modifier = Modifier.fillMaxSize()) {
                key(appState.uiStyle) {
                    if (appState.uiStyle == UI_STYLE_MATERIAL) {
                        MaterialAppContent(active, padding)
                    } else {
                        AppContent(active, padding)
                    }
                }
                LegacyPackageMigrationDialog(
                    state = legacyMigrationState.value,
                    onAcknowledge = {
                        LegacyPackageMigration.acknowledgeNotice(context)
                        legacyMigrationState.value = null
                    },
                    onRetryUninstall = {
                        val current = legacyMigrationState.value as? LegacyMigrationDialogState.Failed ?: return@LegacyPackageMigrationDialog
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
                if (legacyMigrationState.value == null) {
                    AddOnInstallDialog(
                        status = addOnDialogStatus.value?.let(AddOnStatusRepository.Status::valueOf),
                        onDismissRequest = {
                            addOnDialogStatus.value = null
                            addOnDialogHandled.value = true
                        },
                    )
                }
                XposedCheckDialog(xposedCheckMessage)
            }
        }
    }
}
