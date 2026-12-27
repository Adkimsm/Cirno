package io.github.adkimsm.cirno.ui.core.utils

import io.github.adkimsm.cirno.GlobalVars
import io.github.adkimsm.cirno.configs.settings.ApplicationSettings
import io.github.adkimsm.cirno.configs.settings.GlobalSettings
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class RootConfigRepositoryResetTest {
    private var originalGlobal: GlobalSettings? = null
    private var originalApplication: ApplicationSettings? = null

    @Before
    fun setUp() {
        originalGlobal = GlobalVars.globalSettings
        originalApplication = GlobalVars.applicationSettings
    }

    @After
    fun tearDown() {
        GlobalVars.globalSettings = originalGlobal
        GlobalVars.applicationSettings = originalApplication
    }

    private fun customizedGlobalSettings(): GlobalSettings = GlobalSettings().apply {
        netlinkUnit = 24
        hookType = GlobalSettings.HOOK_TYPE_MILLET
        freezerMode = GlobalSettings.FREEZER_MODE_FROZEN
        freezeDelay = 20
        wakeFreezeDelay = 90
        networkSpeedThreshold = 524288
        batteryOptimizationMode = GlobalSettings.BATTERY_OPT_MODE_APP
        logLevel = GlobalSettings.LOG_LEVEL_DEBUG
    }

    private fun customizedApplicationSettings(): ApplicationSettings = ApplicationSettings().apply {
        whiteApps.add("com.example.white#0")
        blackApps.add("com.example.black#0")
        ongoingNotificationApps.add("com.example.notify#0")
        backgroundOomAdjApps["com.example.oom#0"] = 500
        batteryOptimizationApps["com.example.battery#0"] = true
    }

    @Test
    fun resetsGlobalAndApplicationSettingsAndNotifiesOnSuccess() {
        val oldGlobal = customizedGlobalSettings()
        val oldApp = customizedApplicationSettings()
        GlobalVars.globalSettings = oldGlobal
        GlobalVars.applicationSettings = oldApp

        var savedGlobalHookType: String? = null
        var savedWhiteAppsEmpty = false
        var notifyCount = 0

        val ok = RootConfigRepository.resetConfig(
            saveConfig = {
                savedGlobalHookType = GlobalVars.globalSettings?.hookType
                savedWhiteAppsEmpty = GlobalVars.applicationSettings?.whiteApps?.isEmpty() == true
                true
            },
            notifyChanged = { notifyCount++ },
        )

        assertTrue(ok)
        assertEquals(GlobalSettings.HOOK_TYPE_AUTO, savedGlobalHookType)
        assertTrue(savedWhiteAppsEmpty)
        assertEquals(1, notifyCount)

        val currentGlobal = GlobalVars.globalSettings!!
        assertNotSame(oldGlobal, currentGlobal)
        assertEquals(0, currentGlobal.netlinkUnit)
        assertEquals(GlobalSettings.HOOK_TYPE_AUTO, currentGlobal.hookType)
        assertEquals(GlobalSettings.FREEZER_MODE_UID, currentGlobal.freezerMode)
        assertEquals(5, currentGlobal.freezeDelay)
        assertEquals(30, currentGlobal.wakeFreezeDelay)
        assertEquals(102400, currentGlobal.networkSpeedThreshold)
        assertEquals(GlobalSettings.BATTERY_OPT_MODE_DISABLED, currentGlobal.batteryOptimizationMode)
        assertEquals(GlobalSettings.LOG_LEVEL_INFO, currentGlobal.logLevel)

        val currentApp = GlobalVars.applicationSettings!!
        assertNotSame(oldApp, currentApp)
        assertTrue(currentApp.whiteApps.isEmpty())
        assertTrue(currentApp.blackApps.isEmpty())
        assertTrue(currentApp.ongoingNotificationApps.isEmpty())
        assertTrue(currentApp.backgroundOomAdjApps.isEmpty())
        assertTrue(currentApp.batteryOptimizationApps.isEmpty())
        assertEquals("fallback", RootConfigRepository.getLastErrorOrDefault("fallback"))
    }

    @Test
    fun rollsBackInMemorySettingsWhenSaveReturnsFalse() {
        val oldGlobal = customizedGlobalSettings()
        val oldApp = customizedApplicationSettings()
        GlobalVars.globalSettings = oldGlobal
        GlobalVars.applicationSettings = oldApp

        var notifyCount = 0
        val ok = RootConfigRepository.resetConfig(
            saveConfig = { false },
            notifyChanged = { notifyCount++ },
        )

        assertFalse(ok)
        assertEquals(0, notifyCount)
        assertSame(oldGlobal, GlobalVars.globalSettings)
        assertSame(oldApp, GlobalVars.applicationSettings)
        assertEquals("清空配置失败", RootConfigRepository.getLastErrorOrDefault("fallback"))
    }

    @Test
    fun rollsBackInMemorySettingsWhenSaveThrows() {
        val oldGlobal = customizedGlobalSettings()
        val oldApp = customizedApplicationSettings()
        GlobalVars.globalSettings = oldGlobal
        GlobalVars.applicationSettings = oldApp

        var notifyCount = 0
        val ok = RootConfigRepository.resetConfig(
            saveConfig = { throw IllegalStateException("su write failed") },
            notifyChanged = { notifyCount++ },
        )

        assertFalse(ok)
        assertEquals(0, notifyCount)
        assertSame(oldGlobal, GlobalVars.globalSettings)
        assertSame(oldApp, GlobalVars.applicationSettings)
        assertEquals("su write failed", RootConfigRepository.getLastErrorOrDefault("fallback"))
    }
}
