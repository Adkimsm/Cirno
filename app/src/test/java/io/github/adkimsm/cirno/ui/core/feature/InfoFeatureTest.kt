package io.github.adkimsm.cirno.ui.core.feature

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InfoFeatureTest {

    @Test
    fun detectsVersionMismatchByFingerprintFirstAndFallsBackToVersionName() {
        val matchingFingerprint = InfoHookStatusState(
            connecting = false,
            statusBinderAvailable = true,
            hookFingerprint = "fp-1",
            hookVersion = "old-version",
        )
        assertFalse(
            isHookVersionMismatch(
                active = true,
                binderState = matchingFingerprint,
                localFingerprint = "fp-1",
                localVersionName = "new-version",
            )
        )

        val mismatchedFingerprint = matchingFingerprint.copy(hookFingerprint = "fp-other")
        assertTrue(
            isHookVersionMismatch(
                active = true,
                binderState = mismatchedFingerprint,
                localFingerprint = "fp-1",
                localVersionName = "old-version",
            )
        )

        val legacyHookMismatch = InfoHookStatusState(
            connecting = false,
            statusBinderAvailable = true,
            hookFingerprint = null,
            hookVersion = "1.0",
        )
        assertTrue(
            isHookVersionMismatch(
                active = true,
                binderState = legacyHookMismatch,
                localFingerprint = "fp-1",
                localVersionName = "2.0",
            )
        )
    }

    @Test
    fun versionMismatchSuppressesOtherErrorBanners() {
        val banners = resolveInfoBannerSpecs(
            active = true,
            binderState = InfoHookStatusState(
                connecting = false,
                statusBinderAvailable = true,
                hasError = true,
                freezerAvailable = false,
                frozenInitFailed = true,
                hookFingerprint = "old-fp",
            ),
            missingRequiredScopes = listOf("system"),
            includeFoolsDay = true,
            localFingerprint = "new-fp",
            localVersionName = "1.0",
        )
        assertEquals(
            listOf(InfoBannerSpec(InfoBannerKind.VersionMismatch, InfoBannerTone.Warning)),
            banners,
        )
    }

    @Test
    fun emitsConnectingAndMissingScopeAndFreezerBanners() {
        val banners = resolveInfoBannerSpecs(
            active = true,
            binderState = InfoHookStatusState(
                connecting = false,
                statusBinderAvailable = true,
                hasError = false,
                freezerAvailable = false,
                frozenInitFailed = true,
                hookFingerprint = "same-fp",
            ),
            missingRequiredScopes = listOf("system"),
            includeFoolsDay = false,
            localFingerprint = "same-fp",
            localVersionName = "1.0",
        )
        assertEquals(
            listOf(
                InfoBannerSpec(InfoBannerKind.MissingScope, InfoBannerTone.Warning),
                InfoBannerSpec(InfoBannerKind.FreezerUnavailable, InfoBannerTone.Warning),
                InfoBannerSpec(InfoBannerKind.FrozenInitFailed, InfoBannerTone.Warning),
            ),
            banners,
        )

        val connectingBanners = resolveInfoBannerSpecs(
            active = false,
            binderState = InfoHookStatusState(connecting = true),
            missingRequiredScopes = emptyList(),
            localFingerprint = "same-fp",
            localVersionName = "1.0",
        )
        assertEquals(
            listOf(
                InfoBannerSpec(InfoBannerKind.NotActive, InfoBannerTone.Warning),
                InfoBannerSpec(InfoBannerKind.Connecting, InfoBannerTone.Info),
            ),
            connectingBanners,
        )
    }
}
