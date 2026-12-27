package io.github.adkimsm.cirno.ui.core.feature

import io.github.adkimsm.cirno.entity.AppItem
import org.junit.Assert.assertEquals
import org.junit.Test

class MonitorFeatureTest {

    private fun app(
        name: String,
        pkg: String,
        system: Boolean = false,
        frozen: Boolean = false,
    ): AppItem = AppItem().apply {
        appName = name
        packageName = pkg
        userId = 0
        systemApp = system
        isFrozen = frozen
    }

    @Test
    fun formatsMemoryAndNetworkSpeed() {
        assertEquals("512KB", formatMonitorMemoryKb(512))
        assertEquals("10MB", formatMonitorMemoryKb(10 * 1024))
        assertEquals("1.50GB", formatMonitorMemoryKb(1536 * 1024))

        assertEquals("500B/s", formatNetworkSpeed(500))
        assertEquals("1.5KB/s", formatNetworkSpeed(1536))
        assertEquals("2.00MB/s", formatNetworkSpeed(2 * 1024 * 1024))
    }

    @Test
    fun sortsUserFrozenFirstThenUserRunningThenSystem() {
        val sysFrozen = app("SysA", "com.sys.a", system = true, frozen = true)
        val userRun = app("UserRun", "com.user.run", system = false, frozen = false)
        val userFrozenB = app("Beta", "com.user.b", system = false, frozen = true)
        val userFrozenA = app("Alpha", "com.user.a", system = false, frozen = true)

        val asc = sortMonitorApps(listOf(sysFrozen, userRun, userFrozenB, userFrozenA), ascending = true)
        assertEquals(listOf("Alpha", "Beta", "UserRun", "SysA"), asc.map { it.appName })

        val desc = sortMonitorApps(listOf(sysFrozen, userRun, userFrozenB, userFrozenA), ascending = false)
        assertEquals(listOf("Beta", "Alpha", "UserRun", "SysA"), desc.map { it.appName })
    }
}
