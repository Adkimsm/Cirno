package io.github.adkimsm.cirno.ui.core.utils

import android.content.Context
import android.os.Build
import com.google.gson.GsonBuilder
import com.google.gson.JsonParser
import com.topjohnwu.superuser.Shell
import com.topjohnwu.superuser.io.SuFile
import com.topjohnwu.superuser.io.SuFileInputStream
import io.github.adkimsm.cirno.BuildConfig
import io.github.adkimsm.cirno.GlobalVars
import io.github.adkimsm.cirno.binder.BinderService
import io.github.adkimsm.cirno.framework.HookAuditStore
import io.github.adkimsm.cirno.provide.StatusBinder
import io.github.adkimsm.cirno.utils.EnvUtils
import io.github.adkimsm.cirno.utils.VersionUtils
import java.io.BufferedOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

object LogExportZipUtils {
    private const val GLOBAL_SETTINGS_FILE = "GlobalSettings.json"
    private const val APPLICATION_SETTINGS_FILE = "ApplicationSettings.json"
    private const val SIGNAL_FILE_LOG_ERROR = "file_log_error"
    private const val REDACTED_VALUE = "<redacted>"

    private val prettyGson = GsonBuilder()
        .setPrettyPrinting()
        .serializeNulls()
        .create()

    private val PROP_LINE_REGEX = Regex("^\\[([^\\]]+)]: \\[(.*)]$")
    private val PROP_START_REGEX = Regex("^\\[([^\\]]+)]: \\[(.*)$")
    private val SENSITIVE_PROP_KEYS = listOf(
        "serialno",
        "serialnumber",
        "imei",
        "meid",
        "macaddr",
        "net.dns",
        "dhcp.",
    )

    data class ExportMeta(
        val exportedAt: String,
        val configSources: Map<String, String>,
        val collectionErrors: List<String>,
    )

    data class AppInfo(
        val packageName: String,
        val versionName: String,
        val versionCode: Int,
        val buildTime: String,
        val buildType: String,
        val hookFingerprint: String,
        val updateChannel: String,
    )

    data class HookStatusInfo(
        val statusBinderAvailable: Boolean,
        val hookVersion: String?,
        val hookFingerprint: String?,
        val versionMismatch: Boolean,
        val deviceType: String?,
        val hookType: String?,
        val availableHookTypes: List<String>,
        val packetAvailable: Boolean,
        val hasError: Boolean,
        val frozenCgroupFailed: Boolean,
        val frozenInitFailed: Boolean,
        val fileLogError: String?,
    )

    data class HookedMethodItem(
        val hookClass: String,
        val target: String,
        val signature: String,
        val dynamic: Boolean,
    )

    data class ProcessHookedMethods(
        val available: Boolean,
        val count: Int,
        val methods: List<HookedMethodItem>,
    )

    data class HookedMethodsReport(
        val available: Boolean,
        val totalCount: Int,
        val processes: Map<String, ProcessHookedMethods>,
    )

    data class FailedMethodItem(
        val hookClass: String,
        val target: String,
        val signature: String?,
        val stage: String,
        val reason: String,
        val ignoreError: Boolean,
    )

    data class ProcessFailedMethods(
        val available: Boolean,
        val count: Int,
        val unexpectedCount: Int,
        val ignoredCount: Int,
        val methods: List<FailedMethodItem>,
    )

    data class FailedMethodsReport(
        val available: Boolean,
        val totalCount: Int,
        val unexpectedCount: Int,
        val ignoredCount: Int,
        val processes: Map<String, ProcessFailedMethods>,
    )

    data class MonitorAppState(
        val app: String,
        val state: String?,
    )

    data class MonitorSnapshotReport(
        val capturedAt: String,
        val available: Boolean,
        val runningCount: Int,
        val apps: List<MonitorAppState>,
    )

    data class XposedFrameworkInfo(
        val active: Boolean,
        val frameworkName: String,
        val frameworkVersion: String,
        val frameworkVersionCode: Long?,
        val apiVersion: Int,
        val frameworkProperties: Long?,
        val frameworkPropertyFlags: List<String>,
        val supportsXposedApi: Boolean,
        val supportsHotReload: Boolean,
    )

    data class XposedScopeInfo(
        val scope: List<String>,
        val missingRequiredScopes: List<String>,
    )

    data class XposedRunningTargetsInfo(
        val supported: Boolean,
        val targets: List<RunningTargetInfo>?,
        val error: String?,
    )

    data class DeviceInfo(
        val manufacturer: String,
        val brand: String,
        val model: String,
        val device: String,
        val product: String,
        val hardware: String,
        val socModel: String,
        val supportedAbis: List<String>,
        val androidRelease: String,
        val sdkInt: Int,
        val previewSdkInt: Int,
        val codename: String,
        val securityPatch: String,
        val fingerprint: String,
        val display: String,
    )

    data class KernelInfo(
        val kernelVersion: String?,
        val selinux: String?,
        val rootAvailable: Boolean,
    )

    data class DiagnosticBundle(
        val meta: ExportMeta,
        val app: AppInfo,
        val globalSettingsJson: String?,
        val applicationSettingsJson: String?,
        val currentLogOpener: () -> InputStream,
        val lastLogOpener: (() -> InputStream)?,
        val hookStatus: HookStatusInfo,
        val hookedMethods: HookedMethodsReport,
        val failedMethods: FailedMethodsReport,
        val monitorSnapshot: MonitorSnapshotReport,
        val xposedFramework: XposedFrameworkInfo,
        val xposedScope: XposedScopeInfo,
        val xposedRunningTargets: XposedRunningTargetsInfo,
        val device: DeviceInfo,
        val kernel: KernelInfo,
        val propsText: String,
        val cgroupText: String,
        val rekernelText: String,
        val configDirText: String,
    )

    sealed class ExportResult {
        data object Success : ExportResult()
        data object LogEmpty : ExportResult()
    }

    fun collectAndWriteZip(context: Context, destFile: File): ExportResult {
        val currentLog = SuFile(GlobalVars.LOG_DIR, "current.log")
        if (!currentLog.exists() || currentLog.length() == 0L) {
            return ExportResult.LogEmpty
        }

        val lastLog = SuFile(GlobalVars.LOG_DIR, "last.log")
        val lastLogOpener: (() -> InputStream)? = if (lastLog.exists() && lastLog.length() > 0L) {
            { SuFileInputStream.open(lastLog) }
        } else {
            null
        }

        val exportedAt = formatIsoTimestamp(Date())
        val collectionErrors = mutableListOf<String>()
        val configSources = linkedMapOf<String, String>()

        val globalSettingsJson = readConfigWithFallback(
            fileName = GLOBAL_SETTINGS_FILE,
            fallback = RootConfigRepository::getGlobalSettingsJsonOrNull,
            sourcesOut = configSources,
            errorsOut = collectionErrors,
        )
        val applicationSettingsJson = readConfigWithFallback(
            fileName = APPLICATION_SETTINGS_FILE,
            fallback = RootConfigRepository::getApplicationSettingsJsonOrNull,
            sourcesOut = configSources,
            errorsOut = collectionErrors,
        )

        val appInfo = AppInfo(
            packageName = BuildConfig.APPLICATION_ID,
            versionName = BuildConfig.VERSION_NAME,
            versionCode = BuildConfig.VERSION_CODE,
            buildTime = BuildConfig.BUILD_TIME,
            buildType = BuildConfig.BUILD_TYPE,
            hookFingerprint = BuildConfig.HOOK_FINGERPRINT,
            updateChannel = runCatching { UpdateChecker.getUpdateChannel(context) }
                .onFailure { collectionErrors += "updateChannel: ${formatError(it)}" }
                .getOrDefault("unknown"),
        )

        val xposedSnapshot = runCatching { XposedServiceStatus.captureDiagnosticSnapshot() }
            .onFailure { collectionErrors += "xposedSnapshot: ${formatError(it)}" }
            .getOrElse {
                XposedDiagnosticSnapshot(
                    active = false,
                    frameworkName = "",
                    frameworkVersion = "",
                    frameworkVersionCode = null,
                    apiVersion = 0,
                    frameworkProperties = null,
                    frameworkPropertyFlags = emptyList(),
                    scope = emptyList(),
                    missingRequiredScopes = emptyList(),
                    supportsXposedApi = false,
                    supportsHotReload = false,
                    runningTargetsSupported = false,
                    runningTargets = null,
                    runningTargetsError = formatError(it),
                )
            }

        val hookStatus = collectHookStatus(xposedSnapshot.active, collectionErrors)

        val systemServerAudit = readOptionalSuText(
            SuFile(GlobalVars.LOG_DIR, HookAuditStore.SYSTEM_SERVER_AUDIT_FILE),
            "hookAuditSystemServer",
            collectionErrors,
        )
        val systemUiAudit = readOptionalSuText(
            SuFile(GlobalVars.LOG_DIR, HookAuditStore.SYSTEM_UI_AUDIT_FILE),
            "hookAuditSystemUi",
            collectionErrors,
        )
        val (hookedMethods, failedMethods) = parseHookAuditJsonl(systemServerAudit, systemUiAudit)

        val monitorSnapshot = collectMonitorSnapshot(exportedAt, collectionErrors)

        val deviceInfo = DeviceInfo(
            manufacturer = Build.MANUFACTURER.orEmpty(),
            brand = Build.BRAND.orEmpty(),
            model = Build.MODEL.orEmpty(),
            device = Build.DEVICE.orEmpty(),
            product = Build.PRODUCT.orEmpty(),
            hardware = Build.HARDWARE.orEmpty(),
            socModel = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) Build.SOC_MODEL.orEmpty() else "",
            supportedAbis = Build.SUPPORTED_ABIS?.toList() ?: emptyList(),
            androidRelease = VersionUtils.getAndroidVersion(),
            sdkInt = Build.VERSION.SDK_INT,
            previewSdkInt = Build.VERSION.PREVIEW_SDK_INT,
            codename = Build.VERSION.CODENAME.orEmpty(),
            securityPatch = Build.VERSION.SECURITY_PATCH.orEmpty(),
            fingerprint = Build.FINGERPRINT.orEmpty(),
            display = Build.DISPLAY.orEmpty(),
        )

        val kernelInfo = collectKernelInfo(collectionErrors)
        val propsText = collectPropsText(collectionErrors)
        val cgroupText = collectCgroupText(collectionErrors)
        val rekernelText = collectRekernelText(collectionErrors)
        val configDirText = collectConfigDirText(collectionErrors)

        val bundle = DiagnosticBundle(
            meta = ExportMeta(
                exportedAt = exportedAt,
                configSources = configSources,
                collectionErrors = collectionErrors,
            ),
            app = appInfo,
            globalSettingsJson = globalSettingsJson,
            applicationSettingsJson = applicationSettingsJson,
            currentLogOpener = { SuFileInputStream.open(currentLog) },
            lastLogOpener = lastLogOpener,
            hookStatus = hookStatus,
            hookedMethods = hookedMethods,
            failedMethods = failedMethods,
            monitorSnapshot = monitorSnapshot,
            xposedFramework = XposedFrameworkInfo(
                active = xposedSnapshot.active,
                frameworkName = xposedSnapshot.frameworkName,
                frameworkVersion = xposedSnapshot.frameworkVersion,
                frameworkVersionCode = xposedSnapshot.frameworkVersionCode,
                apiVersion = xposedSnapshot.apiVersion,
                frameworkProperties = xposedSnapshot.frameworkProperties,
                frameworkPropertyFlags = xposedSnapshot.frameworkPropertyFlags,
                supportsXposedApi = xposedSnapshot.supportsXposedApi,
                supportsHotReload = xposedSnapshot.supportsHotReload,
            ),
            xposedScope = XposedScopeInfo(
                scope = xposedSnapshot.scope,
                missingRequiredScopes = xposedSnapshot.missingRequiredScopes,
            ),
            xposedRunningTargets = XposedRunningTargetsInfo(
                supported = xposedSnapshot.runningTargetsSupported,
                targets = xposedSnapshot.runningTargets,
                error = xposedSnapshot.runningTargetsError,
            ),
            device = deviceInfo,
            kernel = kernelInfo,
            propsText = propsText,
            cgroupText = cgroupText,
            rekernelText = rekernelText,
            configDirText = configDirText,
        )

        destFile.outputStream().use { output ->
            writeDiagnosticZip(output, bundle)
        }
        return ExportResult.Success
    }

    internal fun writeDiagnosticZip(output: OutputStream, bundle: DiagnosticBundle) {
        ZipOutputStream(BufferedOutputStream(output)).use { zip ->
            writeTextEntry(zip, "meta.json", prettyGson.toJson(bundle.meta))
            writeTextEntry(zip, "app.json", prettyGson.toJson(bundle.app))

            bundle.globalSettingsJson?.let {
                writeTextEntry(zip, "config/$GLOBAL_SETTINGS_FILE", it)
            }
            bundle.applicationSettingsJson?.let {
                writeTextEntry(zip, "config/$APPLICATION_SETTINGS_FILE", it)
            }

            writeStreamEntry(zip, "logs/current.log", bundle.currentLogOpener)
            bundle.lastLogOpener?.let { opener ->
                writeStreamEntry(zip, "logs/last.log", opener)
            }

            writeTextEntry(zip, "hook/status.json", prettyGson.toJson(bundle.hookStatus))
            writeTextEntry(zip, "hook/hooked_methods.json", prettyGson.toJson(bundle.hookedMethods))
            writeTextEntry(zip, "hook/failed_methods.json", prettyGson.toJson(bundle.failedMethods))
            writeTextEntry(zip, "hook/monitor_snapshot.json", prettyGson.toJson(bundle.monitorSnapshot))

            writeTextEntry(zip, "xposed/framework.json", prettyGson.toJson(bundle.xposedFramework))
            writeTextEntry(zip, "xposed/scope.json", prettyGson.toJson(bundle.xposedScope))
            writeTextEntry(zip, "xposed/running_targets.json", prettyGson.toJson(bundle.xposedRunningTargets))

            writeTextEntry(zip, "system/device.json", prettyGson.toJson(bundle.device))
            writeTextEntry(zip, "system/kernel.json", prettyGson.toJson(bundle.kernel))
            writeTextEntry(zip, "system/props.txt", bundle.propsText)
            writeTextEntry(zip, "system/cgroup.txt", bundle.cgroupText)
            writeTextEntry(zip, "system/rekernel.txt", bundle.rekernelText)
            writeTextEntry(zip, "system/config_dir.txt", bundle.configDirText)
        }
    }

    internal fun redactPropsLines(lines: List<String>): String {
        val sb = StringBuilder()
        var redactingContinuation = false
        for (line in lines) {
            if (redactingContinuation) {
                if (line.endsWith("]")) {
                    redactingContinuation = false
                }
                continue
            }
            val fullMatch = PROP_LINE_REGEX.matchEntire(line)
            if (fullMatch != null) {
                val key = fullMatch.groupValues[1]
                if (isSensitivePropKey(key)) {
                    sb.append('[').append(key).append("]: [").append(REDACTED_VALUE).append("]\n")
                } else {
                    sb.append(line).append('\n')
                }
                continue
            }
            val startMatch = PROP_START_REGEX.matchEntire(line)
            if (startMatch != null) {
                val key = startMatch.groupValues[1]
                if (isSensitivePropKey(key)) {
                    sb.append('[').append(key).append("]: [").append(REDACTED_VALUE).append("]\n")
                    redactingContinuation = true
                } else {
                    sb.append(line).append('\n')
                }
                continue
            }
            sb.append(line).append('\n')
        }
        return sb.toString()
    }

    internal fun parseHookAuditJsonl(
        systemServerJsonl: String?,
        systemUiJsonl: String?,
    ): Pair<HookedMethodsReport, FailedMethodsReport> {
        val systemServerParsed = parseSingleProcessAudit(systemServerJsonl)
        val systemUiParsed = parseSingleProcessAudit(systemUiJsonl)

        val hookedProcesses = linkedMapOf(
            "system_server" to ProcessHookedMethods(
                available = systemServerParsed.available,
                count = systemServerParsed.hooked.size,
                methods = systemServerParsed.hooked,
            ),
            "com.android.systemui" to ProcessHookedMethods(
                available = systemUiParsed.available,
                count = systemUiParsed.hooked.size,
                methods = systemUiParsed.hooked,
            ),
        )
        val hookedReport = HookedMethodsReport(
            available = systemServerParsed.available || systemUiParsed.available,
            totalCount = systemServerParsed.hooked.size + systemUiParsed.hooked.size,
            processes = hookedProcesses,
        )

        val systemServerUnexpected = systemServerParsed.failed.count { !it.ignoreError }
        val systemServerIgnored = systemServerParsed.failed.size - systemServerUnexpected
        val systemUiUnexpected = systemUiParsed.failed.count { !it.ignoreError }
        val systemUiIgnored = systemUiParsed.failed.size - systemUiUnexpected

        val failedProcesses = linkedMapOf(
            "system_server" to ProcessFailedMethods(
                available = systemServerParsed.available,
                count = systemServerParsed.failed.size,
                unexpectedCount = systemServerUnexpected,
                ignoredCount = systemServerIgnored,
                methods = systemServerParsed.failed,
            ),
            "com.android.systemui" to ProcessFailedMethods(
                available = systemUiParsed.available,
                count = systemUiParsed.failed.size,
                unexpectedCount = systemUiUnexpected,
                ignoredCount = systemUiIgnored,
                methods = systemUiParsed.failed,
            ),
        )
        val failedReport = FailedMethodsReport(
            available = systemServerParsed.available || systemUiParsed.available,
            totalCount = systemServerParsed.failed.size + systemUiParsed.failed.size,
            unexpectedCount = systemServerUnexpected + systemUiUnexpected,
            ignoredCount = systemServerIgnored + systemUiIgnored,
            processes = failedProcesses,
        )

        return hookedReport to failedReport
    }

    private data class ParsedProcessAudit(
        val available: Boolean,
        val hooked: List<HookedMethodItem>,
        val failed: List<FailedMethodItem>,
    )

    private fun parseSingleProcessAudit(rawJsonl: String?): ParsedProcessAudit {
        if (rawJsonl == null) {
            return ParsedProcessAudit(available = false, hooked = emptyList(), failed = emptyList())
        }
        val activeByHookId = LinkedHashMap<Int, MutableList<HookedMethodItem>>()
        val failed = mutableListOf<FailedMethodItem>()

        for (line in rawJsonl.lineSequence()) {
            val trimmed = line.trim()
            if (trimmed.isEmpty()) continue
            try {
                val obj = JsonParser.parseString(trimmed).asJsonObject
                val op = obj.get("op")?.asString ?: continue
                val hookId = obj.get("hookId")?.asInt ?: -1
                when (op) {
                    "hooked" -> {
                        val item = HookedMethodItem(
                            hookClass = obj.get("hookClass")?.asString.orEmpty(),
                            target = obj.get("target")?.asString.orEmpty(),
                            signature = obj.get("signature")?.asString.orEmpty(),
                            dynamic = obj.get("dynamic")?.asBoolean ?: false,
                        )
                        activeByHookId.getOrPut(hookId) { mutableListOf() }.add(item)
                    }
                    "unhooked" -> {
                        activeByHookId.remove(hookId)
                    }
                    "failed" -> {
                        val sigEl = obj.get("signature")
                        val signature = if (sigEl != null && !sigEl.isJsonNull) sigEl.asString else null
                        failed += FailedMethodItem(
                            hookClass = obj.get("hookClass")?.asString.orEmpty(),
                            target = obj.get("target")?.asString.orEmpty(),
                            signature = signature,
                            stage = obj.get("stage")?.asString.orEmpty(),
                            reason = obj.get("reason")?.asString.orEmpty(),
                            ignoreError = obj.get("ignoreError")?.asBoolean ?: false,
                        )
                    }
                }
            } catch (_: Throwable) {
                // Skip malformed or truncated audit lines.
            }
        }

        val hooked = activeByHookId.values.flatten()
        return ParsedProcessAudit(available = true, hooked = hooked, failed = failed)
    }

    private fun isSensitivePropKey(key: String): Boolean {
        val lower = key.lowercase(Locale.ROOT)
        return SENSITIVE_PROP_KEYS.any { lower.contains(it) }
    }

    private fun readConfigWithFallback(
        fileName: String,
        fallback: () -> String?,
        sourcesOut: MutableMap<String, String>,
        errorsOut: MutableList<String>,
    ): String? {
        val diskFile = SuFile(GlobalVars.CONFIG_DIR, fileName)
        val diskContent = runCatching {
            if (!diskFile.exists()) null else SuFileInputStream.open(diskFile).use {
                String(it.readBytes(), StandardCharsets.UTF_8)
            }
        }.onFailure {
            errorsOut += "config($fileName) disk read: ${formatError(it)}"
        }.getOrNull()

        if (diskContent != null) {
            sourcesOut[fileName] = "disk"
            return diskContent
        }

        val memoryContent = runCatching { fallback() }
            .onFailure { errorsOut += "config($fileName) memory fallback: ${formatError(it)}" }
            .getOrNull()

        if (memoryContent != null) {
            sourcesOut[fileName] = "memory_fallback"
            return memoryContent
        }

        sourcesOut[fileName] = "unavailable"
        return null
    }

    private fun readOptionalSuText(
        file: SuFile,
        label: String,
        errorsOut: MutableList<String>,
    ): String? {
        return runCatching {
            if (!file.exists()) return null
            SuFileInputStream.open(file).use {
                String(it.readBytes(), StandardCharsets.UTF_8)
            }
        }.onFailure {
            errorsOut += "$label: ${formatError(it)}"
        }.getOrNull()
    }

    private fun collectHookStatus(
        xposedActive: Boolean,
        errorsOut: MutableList<String>,
    ): HookStatusInfo {
        val snapshot = runCatching { HookStatusRepository.loadHookStatusSnapshot() }
            .onFailure { errorsOut += "hookStatus: ${formatError(it)}" }
            .getOrElse { HookStatusRepository.HookStatusSnapshot(statusBinderAvailable = false) }

        val fileLogError = runCatching {
            StatusBinder.getInstance()?.getSignal(SIGNAL_FILE_LOG_ERROR)?.takeIf { it.isNotBlank() }
        }.onFailure {
            errorsOut += "fileLogError: ${formatError(it)}"
        }.getOrNull()

        val versionMismatch = if (!xposedActive || !snapshot.statusBinderAvailable) {
            false
        } else if (snapshot.hookFingerprint != null) {
            snapshot.hookFingerprint != BuildConfig.HOOK_FINGERPRINT
        } else {
            snapshot.hookVersion != null && snapshot.hookVersion != BuildConfig.VERSION_NAME
        }

        return HookStatusInfo(
            statusBinderAvailable = snapshot.statusBinderAvailable,
            hookVersion = snapshot.hookVersion,
            hookFingerprint = snapshot.hookFingerprint,
            versionMismatch = versionMismatch,
            deviceType = snapshot.deviceType,
            hookType = snapshot.hookType,
            availableHookTypes = snapshot.availableHookTypes,
            packetAvailable = snapshot.packetAvailable,
            hasError = snapshot.hasError,
            frozenCgroupFailed = snapshot.frozenCgroupFailed,
            frozenInitFailed = snapshot.frozenInitFailed,
            fileLogError = fileLogError,
        )
    }

    private fun collectMonitorSnapshot(
        capturedAt: String,
        errorsOut: MutableList<String>,
    ): MonitorSnapshotReport {
        val snapshot = runCatching { BinderService.getMonitorSnapshot() }
            .onFailure { errorsOut += "monitorSnapshot: ${formatError(it)}" }
            .getOrNull()
            ?: return MonitorSnapshotReport(
                capturedAt = capturedAt,
                available = false,
                runningCount = 0,
                apps = emptyList(),
            )

        val running = snapshot.running ?: emptyList()
        val states = snapshot.frozenStates ?: emptyList()
        val apps = running.mapIndexed { index, app ->
            MonitorAppState(
                app = app,
                state = states.getOrNull(index),
            )
        }
        return MonitorSnapshotReport(
            capturedAt = capturedAt,
            available = true,
            runningCount = apps.size,
            apps = apps,
        )
    }

    private fun collectKernelInfo(errorsOut: MutableList<String>): KernelInfo {
        val rootAvailable = runCatching { EnvUtils.checkRoot() }
            .onFailure { errorsOut += "rootCheck: ${formatError(it)}" }
            .getOrDefault(false)
        val kernelVersion = runShellSingleLine("uname -a || cat /proc/version", "kernelVersion", errorsOut)
        val selinux = runShellSingleLine("getenforce", "selinux", errorsOut)
        return KernelInfo(
            kernelVersion = kernelVersion,
            selinux = selinux,
            rootAvailable = rootAvailable,
        )
    }

    private fun collectPropsText(errorsOut: MutableList<String>): String {
        val lines = runShellLines("getprop", "getprop", errorsOut)
        if (lines.isEmpty()) return ""
        return redactPropsLines(lines)
    }

    private fun collectCgroupText(errorsOut: MutableList<String>): String {
        val uidAvailable = runCatching { RootFreezerRepository.isUidFreezerAvailable() }
            .onFailure { errorsOut += "uidFreezerAvailable: ${formatError(it)}" }
            .getOrDefault(false)
        val frozenAvailable = runCatching { RootFreezerRepository.isFrozenFreezerAvailable() }
            .onFailure { errorsOut += "frozenFreezerAvailable: ${formatError(it)}" }
            .getOrDefault(false)

        val lines = runShellLines(
            """
            for p in /sys/fs/cgroup/frozen /sys/fs/cgroup/unfrozen /sys/fs/cgroup/frozen/cgroup.freeze /sys/fs/cgroup/unfrozen/cgroup.freeze /sys/fs/cgroup/uid_0/cgroup.freeze /sys/fs/cgroup/uid_1000/cgroup.freeze /sys/fs/cgroup/system/uid_0/cgroup.freeze; do
              if [ -e "${'$'}p" ]; then
                ls -ld "${'$'}p" 2>&1
              else
                echo "MISSING ${'$'}p"
              fi
            done
            echo "--- freeze values ---"
            for f in /sys/fs/cgroup/frozen/cgroup.freeze /sys/fs/cgroup/unfrozen/cgroup.freeze; do
              if [ -r "${'$'}f" ]; then
                echo "${'$'}f=$(cat "${'$'}f" 2>&1)"
              else
                echo "${'$'}f=<unreadable>"
              fi
            done
            """.trimIndent(),
            "cgroupNodes",
            errorsOut,
        )
        return buildString {
            appendLine("uidFreezerAvailable=$uidAvailable")
            appendLine("frozenFreezerAvailable=$frozenAvailable")
            appendLine("--- nodes ---")
            lines.forEach { appendLine(it) }
        }
    }

    private fun collectRekernelText(errorsOut: MutableList<String>): String {
        val lines = runShellLines(
            """
            if [ -e /proc/rekernel ]; then
              echo "exists=true"
              ls -la /proc/rekernel 2>&1
            else
              echo "exists=false"
            fi
            """.trimIndent(),
            "rekernelProc",
            errorsOut,
        )
        return lines.joinToString("\n", postfix = if (lines.isEmpty()) "" else "\n")
    }

    private fun collectConfigDirText(errorsOut: MutableList<String>): String {
        val lines = runShellLines(
            """
            echo "=== ${GlobalVars.CONFIG_DIR} ==="
            ls -la ${GlobalVars.CONFIG_DIR} 2>&1
            echo "=== ${GlobalVars.LOG_DIR} ==="
            ls -la ${GlobalVars.LOG_DIR} 2>&1
            """.trimIndent(),
            "configDirListing",
            errorsOut,
        )
        return lines.joinToString("\n", postfix = if (lines.isEmpty()) "" else "\n")
    }

    private fun runShellSingleLine(
        command: String,
        label: String,
        errorsOut: MutableList<String>,
    ): String? {
        return runShellLines(command, label, errorsOut).firstOrNull { it.isNotBlank() }?.trim()
    }

    private fun runShellLines(
        command: String,
        label: String,
        errorsOut: MutableList<String>,
    ): List<String> {
        return runCatching {
            val result = Shell.cmd(command).exec()
            if (!result.isSuccess && result.out.isEmpty()) {
                val err = result.err.joinToString("; ").ifBlank { "exit=${result.code}" }
                errorsOut += "$label: $err"
            }
            result.out
        }.onFailure {
            errorsOut += "$label: ${formatError(it)}"
        }.getOrDefault(emptyList())
    }

    private fun writeTextEntry(zip: ZipOutputStream, name: String, content: String) {
        zip.putNextEntry(ZipEntry(name))
        zip.write(content.toByteArray(StandardCharsets.UTF_8))
        zip.closeEntry()
    }

    private fun writeStreamEntry(
        zip: ZipOutputStream,
        name: String,
        opener: () -> InputStream,
    ) {
        zip.putNextEntry(ZipEntry(name))
        opener().use { input ->
            input.copyTo(zip)
        }
        zip.closeEntry()
    }

    private fun formatIsoTimestamp(date: Date): String {
        return SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US).format(date)
    }

    private fun formatError(throwable: Throwable): String {
        val message = throwable.message
        return if (message.isNullOrBlank()) {
            throwable.javaClass.simpleName
        } else {
            "${throwable.javaClass.simpleName}: $message"
        }
    }
}
