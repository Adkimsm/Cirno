package io.github.adkimsm.cirno.ui.core.feature

import io.github.adkimsm.cirno.entity.AppItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AppListFeatureTest {

    private fun app(
        name: String,
        pkg: String,
        configure: AppItem.() -> Unit = {},
    ): AppItem = AppItem().apply {
        appName = name
        packageName = pkg
        userId = 0
        configure()
    }

    @Test
    fun resolvesBlockAutostartBadgeAndPriority() {
        val autostartApp = app("Auto", "com.example.auto") {
            blockAutostart = true
        }
        assertEquals(
            AppBadgeSpec(AppBadgeKind.BlockAutostart, AppBadgeTone.Danger),
            resolveAppPrimaryBadge(autostartApp),
        )

        val blackBeatsAutostart = app("Black", "com.example.black") {
            black = true
            blockAutostart = true
        }
        assertEquals(
            AppBadgeSpec(AppBadgeKind.Black, AppBadgeTone.Danger),
            resolveAppPrimaryBadge(blackBeatsAutostart),
        )

        val plainApp = app("Plain", "com.example.plain")
        assertNull(resolveAppPrimaryBadge(plainApp))
    }

    @Test
    fun sortsConfiguredAppsFirstThenByNameDirection() {
        val plainA = app("Alpha", "com.example.a")
        val configuredZ = app("Zeta", "com.example.z") { blockAutostart = true }
        val configuredB = app("Beta", "com.example.b") { white = true }

        val asc = sortConfiguredApps(listOf(plainA, configuredZ, configuredB), ascending = true)
        assertEquals(listOf("Beta", "Zeta", "Alpha"), asc.map { it.appName })

        val desc = sortConfiguredApps(listOf(plainA, configuredZ, configuredB), ascending = false)
        assertEquals(listOf("Zeta", "Beta", "Alpha"), desc.map { it.appName })
    }
}
