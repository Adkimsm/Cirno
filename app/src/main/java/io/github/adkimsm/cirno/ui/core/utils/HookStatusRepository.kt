package io.github.adkimsm.cirno.ui.core.utils

import com.google.gson.Gson
import com.google.gson.JsonParser
import io.github.adkimsm.cirno.provide.StatusBinder
import io.github.adkimsm.cirno.log.Diagnostics

object HookStatusRepository {
    data class HookStatusSnapshot(
        val statusBinderAvailable: Boolean,
        val hasError: Boolean = false,
        val frozenCgroupFailed: Boolean = false,
        val frozenInitFailed: Boolean = false,
        val hookVersion: String? = null,
        val hookFingerprint: String? = null,
        val deviceType: String? = null,
        val hookType: String? = null,
        val availableHookTypes: List<String> = emptyList(),
        val packetAvailable: Boolean = false,
    )

    private val gson = Gson()

    fun loadHookStatusSnapshot(): HookStatusSnapshot {
        val status = StatusBinder.getInstance() ?: return HookStatusSnapshot(statusBinderAvailable = false)
        return try {
            val snapshotJson = status.getStatusSnapshot()
            if (snapshotJson.isNullOrBlank()) {
                return HookStatusSnapshot(statusBinderAvailable = false)
            }
            val obj = JsonParser.parseString(snapshotJson).asJsonObject
            HookStatusSnapshot(
                statusBinderAvailable = true,
                hasError = obj.get("error")?.asString == "1",
                frozenCgroupFailed = obj.get("frozen_cgroup_failed")?.asBoolean ?: false,
                frozenInitFailed = obj.get("frozen_init_failed")?.asBoolean ?: false,
                hookVersion = obj.get("hook_version")?.asString?.takeIf { it.isNotBlank() },
                hookFingerprint = obj.get("hook_fingerprint")?.asString?.takeIf { it.isNotBlank() },
                deviceType = obj.get("device_type")?.asString?.takeIf { it.isNotBlank() },
                hookType = obj.get("hook_type")?.asString?.takeIf { it.isNotBlank() },
                availableHookTypes = obj.get("available_hook_types")?.asJsonArray?.map { it.asString } ?: emptyList(),
                packetAvailable = obj.get("packet_available")?.asBoolean ?: false,
            )
        } catch (error: Throwable) {
            Diagnostics.warnUi("ui side hook 状态快照读取失败", error)
            HookStatusSnapshot(statusBinderAvailable = false)
        }
    }

    fun isPacketAvailable(): Boolean {
        val status = StatusBinder.getInstance() ?: return false
        return try {
            status.isPacketAvailable
        } catch (error: Throwable) {
            Diagnostics.warnUi("ui side 网络包功能状态读取失败", error)
            false
        }
    }

    fun getHookVersion(): String? {
        val status = StatusBinder.getInstance() ?: return null
        return try {
            status.hookVersion.takeIf { !it.isNullOrBlank() }
        } catch (error: Throwable) {
            Diagnostics.warnUi("ui side hook 版本读取失败", error)
            null
        }
    }
}
