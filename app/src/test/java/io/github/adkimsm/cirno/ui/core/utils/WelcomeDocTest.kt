package io.github.adkimsm.cirno.ui.core.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WelcomeDocTest {

    @Test
    fun promptsWhenRootAvailableAndNeverOpened() {
        assertTrue(
            UiPrefs.shouldPromptWelcomeDoc(
                hasRoot = true,
                dismissedThisSession = false,
                hasOpenedDoc = false,
            )
        )
    }

    @Test
    fun doesNotPromptWhenAlreadyOpenedOrDismissedOrWithoutRoot() {
        assertFalse(
            UiPrefs.shouldPromptWelcomeDoc(
                hasRoot = true,
                dismissedThisSession = false,
                hasOpenedDoc = true,
            )
        )
        assertFalse(
            UiPrefs.shouldPromptWelcomeDoc(
                hasRoot = true,
                dismissedThisSession = true,
                hasOpenedDoc = false,
            )
        )
        assertFalse(
            UiPrefs.shouldPromptWelcomeDoc(
                hasRoot = false,
                dismissedThisSession = false,
                hasOpenedDoc = false,
            )
        )
    }

    @Test
    fun defersWelcomeDocDialogUntilHigherPriorityDialogsClear() {
        assertFalse(
            UiPrefs.shouldShowWelcomeDocDialog(
                pending = true,
                hasMigrationDialog = true,
                hasXposedCheckDialog = false,
            )
        )
        assertFalse(
            UiPrefs.shouldShowWelcomeDocDialog(
                pending = true,
                hasMigrationDialog = false,
                hasXposedCheckDialog = true,
            )
        )
        assertFalse(
            UiPrefs.shouldShowWelcomeDocDialog(
                pending = false,
                hasMigrationDialog = false,
                hasXposedCheckDialog = false,
            )
        )
        assertTrue(
            UiPrefs.shouldShowWelcomeDocDialog(
                pending = true,
                hasMigrationDialog = false,
                hasXposedCheckDialog = false,
            )
        )
    }

    @Test
    fun marksOpenedOnlyWhenOpeningDocsSucceeds() {
        var openedUrl: String? = null
        var marked = false

        val success = UiPrefs.openWelcomeDoc(
            openUri = { openedUrl = it },
            markOpened = { marked = true },
        )

        assertTrue(success)
        assertEquals(UiPrefs.DOCS_URL, openedUrl)
        assertTrue(marked)
    }

    @Test
    fun doesNotMarkOpenedWhenOpeningDocsThrows() {
        var marked = false

        val success = UiPrefs.openWelcomeDoc(
            openUri = { throw IllegalStateException("no browser") },
            markOpened = { marked = true },
        )

        assertFalse(success)
        assertFalse(marked)
    }
}
