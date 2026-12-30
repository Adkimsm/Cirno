package io.github.adkimsm.cirno.ui.core.utils

import com.google.gson.JsonParser
import io.github.libxposed.service.XposedService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.util.zip.ZipInputStream

class LogExportZipUtilsTest {

    @Test
    fun writeDiagnosticZipProducesExpectedDirectoryStructureAndValidJson() {
        val (hooked, failed) = LogExportZipUtils.parseHookAuditJsonl(
            systemServerJsonl = """
                {"op":"hooked","hookId":1,"hookClass":"ANRHook","target":"com.android.server.am.AnrHelper#appNotResponding","signature":"com.android.server.am.AnrHelper#appNotResponding(int)","dynamic":false}
                {"op":"hooked","hookId":2,"hookClass":"RecorderEventHook","target":"android.media.AudioService#rec","signature":"android.media.AudioService#rec()","dynamic":false}
                {"op":"unhooked","hookId":2}
                {"op":"failed","hookId":3,"hookClass":"XiaomiFreezeDenyHook","target":"com.miui.server.greeze.GreezeManagerService#freeze","stage":"not_found","reason":"target not found","ignoreError":true}
                {"op":"failed","hookId":4,"hookClass":"WindowAddHook","target":"com.android.server.wm.WindowManagerService#addWindow","signature":"com.android.server.wm.WindowManagerService#addWindow()","stage":"hook","reason":"HookFailedError: boom","ignoreError":false}
            """.trimIndent(),
            systemUiJsonl = """
                {"op":"hooked","hookId":10,"hookClass":"NotificationInteractionHook","target":"com.android.systemui.statusbar.NotificationActivityStarter#start","signature":"com.android.systemui.statusbar.NotificationActivityStarter#start()","dynamic":false}
            """.trimIndent(),
        )

        val bundle = LogExportZipUtils.DiagnosticBundle(
            meta = LogExportZipUtils.ExportMeta(
                exportedAt = "2026-12-30T13:30:00+08:00",
                configSources = linkedMapOf(
                    "GlobalSettings.json" to "disk",
                    "ApplicationSettings.json" to "disk",
                ),
                collectionErrors = emptyList(),
            ),
            app = LogExportZipUtils.AppInfo(
                packageName = "io.github.adkimsm.cirno",
                versionName = "9-20261230",
                versionCode = 9,
                buildTime = "20261230",
                buildType = "debug",
                hookFingerprint = "abc123",
                updateChannel = "release",
            ),
            globalSettingsJson = """{"logLevel":"debug"}""",
            applicationSettingsJson = """{"whiteApps":["com.example.foo#0"]}""",
            currentLogOpener = { ByteArrayInputStream("2026-12-30 13:00:00 调试 -> current\n".toByteArray(StandardCharsets.UTF_8)) },
            lastLogOpener = { ByteArrayInputStream("2026-12-30 12:00:00 信息 -> last\n".toByteArray(StandardCharsets.UTF_8)) },
            hookStatus = LogExportZipUtils.HookStatusInfo(
                statusBinderAvailable = true,
                hookVersion = "9-20261230",
                hookFingerprint = "abc123",
                versionMismatch = false,
                deviceType = "xiaomi",
                hookType = "Millet",
                availableHookTypes = listOf("Millet", "Re-Kernel eBPF"),
                packetAvailable = true,
                hasError = false,
                frozenCgroupFailed = false,
                frozenInitFailed = false,
                fileLogError = null,
            ),
            hookedMethods = hooked,
            failedMethods = failed,
            monitorSnapshot = LogExportZipUtils.MonitorSnapshotReport(
                capturedAt = "2026-12-30T13:30:00+08:00",
                available = true,
                runningCount = 1,
                apps = listOf(LogExportZipUtils.MonitorAppState("com.example.app:0", "V2(1/1) RSS[100] CPU[0.0]")),
            ),
            xposedFramework = LogExportZipUtils.XposedFrameworkInfo(
                active = true,
                frameworkName = "LSPosed",
                frameworkVersion = "2.2.3",
                frameworkVersionCode = 7982L,
                apiVersion = 102,
                frameworkProperties = 7L,
                frameworkPropertyFlags = listOf("PROP_CAP_SYSTEM", "PROP_CAP_REMOTE", "PROP_RT_API_PROTECTION"),
                supportsXposedApi = true,
                supportsHotReload = true,
            ),
            xposedScope = LogExportZipUtils.XposedScopeInfo(
                scope = listOf("system", "com.android.systemui"),
                missingRequiredScopes = emptyList(),
            ),
            xposedRunningTargets = LogExportZipUtils.XposedRunningTargetsInfo(
                supported = true,
                targets = listOf(
                    RunningTargetInfo("system_server", 1000, 1234, "UP_TO_DATE", 9L),
                    RunningTargetInfo("com.android.systemui", 1000, 2345, "UP_TO_DATE", 9L),
                ),
                error = null,
            ),
            device = LogExportZipUtils.DeviceInfo(
                manufacturer = "Xiaomi",
                brand = "Xiaomi",
                model = "24031PN0DC",
                device = "aurora",
                product = "aurora",
                hardware = "qcom",
                socModel = "SM8650",
                supportedAbis = listOf("arm64-v8a"),
                androidRelease = "16",
                sdkInt = 36,
                previewSdkInt = 0,
                codename = "REL",
                securityPatch = "2026-12-01",
                fingerprint = "Xiaomi/aurora:16/TEST",
                display = "OS3.0",
            ),
            kernel = LogExportZipUtils.KernelInfo(
                kernelVersion = "Linux localhost 6.6.0",
                selinux = "Enforcing",
                rootAvailable = true,
            ),
            propsText = "[ro.mi.os.version.name]: [OS3.0]\n",
            cgroupText = "uidFreezerAvailable=true\nfrozenFreezerAvailable=true\n",
            rekernelText = "exists=false\n",
            configDirText = "=== /data/system/Cirno ===\n",
        )

        val baos = ByteArrayOutputStream()
        LogExportZipUtils.writeDiagnosticZip(baos, bundle)

        val entries = readZipEntries(baos.toByteArray())
        val expectedNames = setOf(
            "meta.json",
            "app.json",
            "config/GlobalSettings.json",
            "config/ApplicationSettings.json",
            "logs/current.log",
            "logs/last.log",
            "hook/status.json",
            "hook/hooked_methods.json",
            "hook/failed_methods.json",
            "hook/monitor_snapshot.json",
            "xposed/framework.json",
            "xposed/scope.json",
            "xposed/running_targets.json",
            "system/device.json",
            "system/kernel.json",
            "system/props.txt",
            "system/cgroup.txt",
            "system/rekernel.txt",
            "system/config_dir.txt",
        )
        assertEquals(expectedNames, entries.keys)

        // Verify all JSON entries parse cleanly.
        entries.filterKeys { it.endsWith(".json") }.forEach { (name, content) ->
            assertNotNull("Invalid JSON in $name", JsonParser.parseString(content))
        }

        val hookedJson = JsonParser.parseString(entries.getValue("hook/hooked_methods.json")).asJsonObject
        assertTrue(hookedJson.get("available").asBoolean)
        assertEquals(2, hookedJson.get("totalCount").asInt)
        assertEquals(
            1,
            hookedJson.getAsJsonObject("processes").getAsJsonObject("system_server").get("count").asInt,
        )
        assertEquals(
            1,
            hookedJson.getAsJsonObject("processes").getAsJsonObject("com.android.systemui").get("count").asInt,
        )

        val failedJson = JsonParser.parseString(entries.getValue("hook/failed_methods.json")).asJsonObject
        assertTrue(failedJson.get("available").asBoolean)
        assertEquals(2, failedJson.get("totalCount").asInt)
        assertEquals(1, failedJson.get("unexpectedCount").asInt)
        assertEquals(1, failedJson.get("ignoredCount").asInt)

        assertTrue(entries.getValue("logs/current.log").contains("current"))
        assertTrue(entries.getValue("logs/last.log").contains("last"))
    }

    @Test
    fun parseHookAuditJsonlHandlesMissingFilesAndCorruptedLinesGracefully() {
        val (missingHooked, missingFailed) = LogExportZipUtils.parseHookAuditJsonl(null, null)
        assertFalse(missingHooked.available)
        assertEquals(0, missingHooked.totalCount)
        assertFalse(missingFailed.available)
        assertEquals(0, missingFailed.totalCount)

        val (partialHooked, partialFailed) = LogExportZipUtils.parseHookAuditJsonl(
            systemServerJsonl = """
                not-valid-json
                {"op":"hooked","hookId":1,"hookClass":"GoodHook","target":"A#b","signature":"A#b()","dynamic":true}
            """.trimIndent(),
            systemUiJsonl = null,
        )
        assertTrue(partialHooked.available)
        assertEquals(1, partialHooked.totalCount)
        assertTrue(partialHooked.processes.getValue("system_server").available)
        assertFalse(partialHooked.processes.getValue("com.android.systemui").available)
        assertTrue(partialHooked.processes.getValue("system_server").methods.single().dynamic)
        assertEquals(0, partialFailed.totalCount)
    }

    @Test
    fun redactPropsLinesRedactsSensitiveIdentifiersWhilePreservingDiagnosticProps() {
        val input = listOf(
            "[ro.boot.serialno]: [ABCDEF123456]",
            "[ril.serialnumber]: [99887766]",
            "[persist.radio.imei]: [860000000000001]",
            "[ro.vendor.meid]: [A100000001]",
            "[ro.boot.wifimacaddr]: [AA:BB:CC:DD:EE:FF]",
            "[net.dns1]: [192.168.1.1]",
            "[dhcp.wlan0.ipaddress]: [192.168.1.100]",
            "[ro.boot.serialconsole]: [0]",
            "[ro.millet.netlink]: [29]",
            "[ro.mi.os.version.name]: [OS3.0]",
            "[persist.sys.millet.handshake]: [true]",
        )

        val output = LogExportZipUtils.redactPropsLines(input)

        assertTrue(output.contains("[ro.boot.serialno]: [<redacted>]"))
        assertTrue(output.contains("[ril.serialnumber]: [<redacted>]"))
        assertTrue(output.contains("[persist.radio.imei]: [<redacted>]"))
        assertTrue(output.contains("[ro.vendor.meid]: [<redacted>]"))
        assertTrue(output.contains("[ro.boot.wifimacaddr]: [<redacted>]"))
        assertTrue(output.contains("[net.dns1]: [<redacted>]"))
        assertTrue(output.contains("[dhcp.wlan0.ipaddress]: [<redacted>]"))
        assertFalse(output.contains("ABCDEF123456"))
        assertFalse(output.contains("860000000000001"))

        assertTrue(output.contains("[ro.boot.serialconsole]: [0]"))
        assertTrue(output.contains("[ro.millet.netlink]: [29]"))
        assertTrue(output.contains("[ro.mi.os.version.name]: [OS3.0]"))
        assertTrue(output.contains("[persist.sys.millet.handshake]: [true]"))
    }

    @Test
    fun parseFrameworkPropertyFlagsDecodesAllKnownBits() {
        assertEquals(emptyList<String>(), parseXposedFrameworkPropertyFlags(0L))
        assertEquals(
            listOf("PROP_CAP_SYSTEM"),
            parseXposedFrameworkPropertyFlags(XposedService.PROP_CAP_SYSTEM),
        )
        assertEquals(
            listOf("PROP_CAP_SYSTEM", "PROP_CAP_REMOTE", "PROP_RT_API_PROTECTION"),
            parseXposedFrameworkPropertyFlags(
                XposedService.PROP_CAP_SYSTEM or XposedService.PROP_CAP_REMOTE or XposedService.PROP_RT_API_PROTECTION,
            ),
        )
    }

    @Test
    fun writeDiagnosticZipOmitsOptionalEntriesWhenUnavailable() {
        val (hooked, failed) = LogExportZipUtils.parseHookAuditJsonl(null, null)
        val bundle = LogExportZipUtils.DiagnosticBundle(
            meta = LogExportZipUtils.ExportMeta(
                exportedAt = "2026-12-30T13:30:00+08:00",
                configSources = mapOf(
                    "GlobalSettings.json" to "unavailable",
                    "ApplicationSettings.json" to "memory_fallback",
                ),
                collectionErrors = listOf("monitorSnapshot: binder missing"),
            ),
            app = LogExportZipUtils.AppInfo("pkg", "1", 1, "0", "debug", "fp", "release"),
            globalSettingsJson = null,
            applicationSettingsJson = """{}""",
            currentLogOpener = { ByteArrayInputStream("only current\n".toByteArray(StandardCharsets.UTF_8)) },
            lastLogOpener = null,
            hookStatus = LogExportZipUtils.HookStatusInfo(
                statusBinderAvailable = false,
                hookVersion = null,
                hookFingerprint = null,
                versionMismatch = false,
                deviceType = null,
                hookType = null,
                availableHookTypes = emptyList(),
                packetAvailable = false,
                hasError = false,
                frozenCgroupFailed = false,
                frozenInitFailed = false,
                fileLogError = null,
            ),
            hookedMethods = hooked,
            failedMethods = failed,
            monitorSnapshot = LogExportZipUtils.MonitorSnapshotReport("2026-12-30T13:30:00+08:00", false, 0, emptyList()),
            xposedFramework = LogExportZipUtils.XposedFrameworkInfo(false, "", "", null, 0, null, emptyList(), true, false),
            xposedScope = LogExportZipUtils.XposedScopeInfo(emptyList(), emptyList()),
            xposedRunningTargets = LogExportZipUtils.XposedRunningTargetsInfo(false, null, null),
            device = LogExportZipUtils.DeviceInfo("", "", "", "", "", "", "", emptyList(), "", 0, 0, "", "", "", ""),
            kernel = LogExportZipUtils.KernelInfo(null, null, false),
            propsText = "",
            cgroupText = "",
            rekernelText = "",
            configDirText = "",
        )

        val baos = ByteArrayOutputStream()
        LogExportZipUtils.writeDiagnosticZip(baos, bundle)
        val entries = readZipEntries(baos.toByteArray())

        assertNull(entries["config/GlobalSettings.json"])
        assertNotNull(entries["config/ApplicationSettings.json"])
        assertNotNull(entries["logs/current.log"])
        assertNull(entries["logs/last.log"])
        assertTrue(entries.getValue("meta.json").contains("monitorSnapshot: binder missing"))
    }

    private fun readZipEntries(bytes: ByteArray): Map<String, String> {
        val result = linkedMapOf<String, String>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                result[entry.name] = zip.readBytes().toString(StandardCharsets.UTF_8)
                zip.closeEntry()
                entry = zip.nextEntry
            }
        }
        return result
    }
}
