package io.github.adkimsm.cirno.ui.core.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LegacyPackageMigrationTest {

    @Test
    fun returnsNoneWhenNotInstalledAndNoPendingNotice() {
        val commands = mutableListOf<String>()
        var pending = false

        val outcome = LegacyPackageMigration.runMigration(
            isTargetInstalled = { false },
            isNoticePending = { pending },
            setNoticePending = { pending = it },
            runCommand = { cmd ->
                commands.add(cmd)
                LegacyPackageMigration.CommandResult(true, "Success")
            },
        )

        assertEquals(LegacyPackageMigration.Outcome.None, outcome)
        assertTrue(commands.isEmpty())
        assertFalse(pending)
    }

    @Test
    fun uninstallsWithPrimaryCommandAndSetsPendingNotice() {
        var installed = true
        var pending = false
        val commands = mutableListOf<String>()

        val outcome = LegacyPackageMigration.runMigration(
            isTargetInstalled = { installed },
            isNoticePending = { pending },
            setNoticePending = { pending = it },
            runCommand = { cmd ->
                commands.add(cmd)
                installed = false
                LegacyPackageMigration.CommandResult(true, "Success")
            },
        )

        assertEquals(LegacyPackageMigration.Outcome.Uninstalled, outcome)
        assertEquals(listOf("pm uninstall ${LegacyPackageMigration.LEGACY_PACKAGE_NAME}"), commands)
        assertTrue(pending)
    }

    @Test
    fun fallsBackToCmdPackageUninstallWhenPmFails() {
        var installed = true
        var pending = false
        val commands = mutableListOf<String>()

        val outcome = LegacyPackageMigration.runMigration(
            isTargetInstalled = { installed },
            isNoticePending = { pending },
            setNoticePending = { pending = it },
            runCommand = { cmd ->
                commands.add(cmd)
                if (cmd.startsWith("cmd package ")) {
                    installed = false
                    LegacyPackageMigration.CommandResult(true, "Success")
                } else {
                    LegacyPackageMigration.CommandResult(false, "Failure [DELETE_FAILED_INTERNAL_ERROR]")
                }
            },
        )

        assertEquals(LegacyPackageMigration.Outcome.Uninstalled, outcome)
        assertEquals(
            listOf(
                "pm uninstall ${LegacyPackageMigration.LEGACY_PACKAGE_NAME}",
                "cmd package uninstall ${LegacyPackageMigration.LEGACY_PACKAGE_NAME}",
            ),
            commands,
        )
        assertTrue(pending)
    }

    @Test
    fun returnsFailedWithoutPendingNoticeWhenAllCommandsFail() {
        var pending = false

        val outcome = LegacyPackageMigration.runMigration(
            isTargetInstalled = { true },
            isNoticePending = { pending },
            setNoticePending = { pending = it },
            runCommand = { cmd ->
                if (cmd.startsWith("pm ")) {
                    LegacyPackageMigration.CommandResult(false, "pm error")
                } else {
                    LegacyPackageMigration.CommandResult(false, "cmd package error")
                }
            },
        )

        assertEquals(LegacyPackageMigration.Outcome.Failed("cmd package error"), outcome)
        assertFalse(pending)
    }

    @Test
    fun keepsShowingUninstalledNoticeUntilAcknowledged() {
        var pending = true
        val commands = mutableListOf<String>()

        val beforeAck = LegacyPackageMigration.runMigration(
            isTargetInstalled = { false },
            isNoticePending = { pending },
            setNoticePending = { pending = it },
            runCommand = { cmd ->
                commands.add(cmd)
                LegacyPackageMigration.CommandResult(true, "Success")
            },
        )
        assertEquals(LegacyPackageMigration.Outcome.Uninstalled, beforeAck)
        assertTrue(commands.isEmpty())

        pending = false
        val afterAck = LegacyPackageMigration.runMigration(
            isTargetInstalled = { false },
            isNoticePending = { pending },
            setNoticePending = { pending = it },
            runCommand = { cmd ->
                commands.add(cmd)
                LegacyPackageMigration.CommandResult(true, "Success")
            },
        )
        assertEquals(LegacyPackageMigration.Outcome.None, afterAck)
        assertTrue(commands.isEmpty())
    }
}
