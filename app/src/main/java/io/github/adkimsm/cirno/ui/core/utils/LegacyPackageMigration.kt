package io.github.adkimsm.cirno.ui.core.utils

import android.content.Context
import android.content.pm.PackageManager
import com.topjohnwu.superuser.Shell
import io.github.adkimsm.cirno.log.Diagnostics

object LegacyPackageMigration {
    const val LEGACY_PACKAGE_NAME = "nep.timeline.cirno"

    private const val PREFS_NAME = "cirno_migration"
    private const val KEY_NOTICE_PENDING = "legacy_migration_notice_pending"

    sealed interface Outcome {
        data object None : Outcome
        data object Uninstalled : Outcome
        data class Failed(val error: String) : Outcome
    }

    internal data class CommandResult(
        val isSuccess: Boolean,
        val output: String,
    )

    fun runIfNeeded(context: Context): Outcome {
        if (context.packageName == LEGACY_PACKAGE_NAME) {
            return Outcome.None
        }
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return runMigration(
            isTargetInstalled = { isMatchingLegacyInstalled(context) },
            isNoticePending = { prefs.getBoolean(KEY_NOTICE_PENDING, false) },
            setNoticePending = { pending ->
                prefs.edit().putBoolean(KEY_NOTICE_PENDING, pending).commit()
            },
            runCommand = ::runRootCommand,
        )
    }

    fun retryUninstall(context: Context): Outcome {
        if (context.packageName == LEGACY_PACKAGE_NAME) {
            return Outcome.None
        }
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return runMigration(
            isTargetInstalled = { isMatchingLegacyInstalled(context) },
            isNoticePending = { true },
            setNoticePending = { pending ->
                prefs.edit().putBoolean(KEY_NOTICE_PENDING, pending).commit()
            },
            runCommand = ::runRootCommand,
        )
    }

    fun acknowledgeNotice(context: Context) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_NOTICE_PENDING, false)
            .apply()
    }

    internal fun runMigration(
        isTargetInstalled: () -> Boolean,
        isNoticePending: () -> Boolean,
        setNoticePending: (Boolean) -> Unit,
        runCommand: (String) -> CommandResult,
    ): Outcome {
        if (!isTargetInstalled()) {
            return if (isNoticePending()) Outcome.Uninstalled else Outcome.None
        }

        val commands = listOf(
            "pm uninstall $LEGACY_PACKAGE_NAME",
            "cmd package uninstall $LEGACY_PACKAGE_NAME",
        )
        var lastError = ""
        for (command in commands) {
            val result = runCommand(command)
            if (!isTargetInstalled()) {
                setNoticePending(true)
                return Outcome.Uninstalled
            }
            if (result.output.isNotBlank()) {
                lastError = result.output
            }
        }

        return Outcome.Failed(lastError.ifBlank { "pm uninstall failed" })
    }

    private fun isMatchingLegacyInstalled(context: Context): Boolean {
        val installed = try {
            context.packageManager.getPackageInfo(LEGACY_PACKAGE_NAME, 0)
            true
        } catch (_: PackageManager.NameNotFoundException) {
            false
        } catch (_: Throwable) {
            false
        }
        if (!installed) {
            return false
        }
        return ApkSignatureVerifier.hasMatchingSignature(context, LEGACY_PACKAGE_NAME)
    }

    private fun runRootCommand(command: String): CommandResult {
        return try {
            val result = Shell.cmd(command).exec()
            val detail = (result.err + result.out)
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .joinToString("\n")
            CommandResult(result.isSuccess, detail)
        } catch (error: Throwable) {
            Diagnostics.warnUi("ui side 卸载旧包命令执行失败: $command", error)
            CommandResult(false, error.message ?: error.javaClass.simpleName)
        }
    }
}
