package io.github.adkimsm.cirno.ui.core.utils

import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import io.github.libxposed.service.HookedTarget
import io.github.libxposed.service.HotReloadResult
import io.github.libxposed.service.XposedService
import io.github.libxposed.service.XposedServiceHelper
import io.github.adkimsm.cirno.binder.BinderService
import io.github.adkimsm.cirno.binder.CirnoBinderProvider
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

private const val API_MIN_SUPPORTED = 101
private const val API_HOT_RELOAD = 102
private const val BINDER_POLL_INTERVAL_MS = 1_000L
private const val HOOK_STATUS_POLL_INTERVAL_MS = 100L
private const val HOT_RELOAD_BINDER_TIMEOUT_MS = 8_000L
private val REQUIRED_SCOPES = listOf("system", "com.android.systemui")

object XposedServiceStatus {
    private const val TAG = "XposedServiceStatus"
    private val started = AtomicBoolean(false)
    private val binderWaitInFlight = AtomicBoolean(false)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val mutableState = mutableStateOf(ModuleStatus())
    private val binderWaitExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "Cirno-Binder").apply { isDaemon = true }
    }
    @Volatile
    private var currentService: XposedService? = null

    val state: State<ModuleStatus> = mutableState

    fun start() {
        if (!started.compareAndSet(false, true)) {
            return
        }

        XposedServiceHelper.registerListener(object : XposedServiceHelper.OnServiceListener {
            override fun onServiceBind(service: XposedService) {
                Log.i(TAG, "Xposed service connected: ${service.frameworkName} ${service.frameworkVersion}")
                currentService = service
                mutableState.value = ModuleStatus(
                    active = true,
                    frameworkName = service.frameworkName,
                    frameworkVersion = service.frameworkVersion,
                    apiVersion = service.apiVersion,
                    scope = runCatching { service.scope }.getOrDefault(emptyList()),
                )
                startBinderWaitIfNeeded()
            }

            override fun onServiceDied(service: XposedService) {
                Log.w(TAG, "Xposed service died: ${service.frameworkName} ${service.frameworkVersion}")
                if (currentService === service) {
                    currentService = null
                }
                binderWaitInFlight.set(false)
                mutableState.value = mutableState.value.copy(
                    active = false,
                    scope = emptyList(),
                    waitingBinder = false,
                    binderChecked = false,
                )
            }
        })
    }

    fun hotReloadRunningTargets(onComplete: (HotReloadOutcome) -> Unit) {
        val service = currentService
        if (service == null || service.apiVersion < API_HOT_RELOAD) {
            mainHandler.post { onComplete(HotReloadOutcome(supported = false)) }
            return
        }

        val targets = runCatching {
            service.runningTargets.filter(::isReloadableTarget)
        }.getOrElse { throwable ->
            mainHandler.post { onComplete(HotReloadOutcome(error = throwable.message ?: throwable.toString())) }
            return
        }

        if (targets.isEmpty()) {
            mainHandler.post { onComplete(HotReloadOutcome(targetCount = 0)) }
            return
        }

        // Capture the binder currently published by the provider so we can wait
        // for the hook to publish a *new* one after the reload completes. The
        // process is not killed during a hot reload, so the old binder may stay
        // alive and would otherwise let the wait finish while the stale (old
        // version) snapshot is still being served.
        val preReloadBinder = currentProviderBinder()

        // 手动热重载携带 force 标记，让 hook 侧 onHotReloading 跳过指纹判断强制执行
        val forceBundle = android.os.Bundle().apply { putBoolean("force", true) }
        val lock = Any()
        val results = mutableListOf<String>()
        var remaining = targets.size
        for (target in targets) {
            runCatching {
                service.hotReloadModule(target, forceBundle) { reloadedTarget, result ->
                    val done: Boolean
                    synchronized(lock) {
                        results += formatHotReloadResult(reloadedTarget, result)
                        remaining -= 1
                        done = remaining == 0
                    }
                    if (done) {
                        waitForBinderThenComplete(
                            HotReloadOutcome(
                                targetCount = targets.size,
                                results = results.toList(),
                            ),
                            preReloadBinder,
                        ) { onComplete(it) }
                    }
                }
            }.onFailure { throwable ->
                val done: Boolean
                synchronized(lock) {
                    results += "${formatTarget(target)}: FAILED - ${throwable.message ?: throwable.javaClass.simpleName}"
                    remaining -= 1
                    done = remaining == 0
                }
                if (done) {
                    waitForBinderThenComplete(
                        HotReloadOutcome(targetCount = targets.size, results = results.toList()),
                        preReloadBinder,
                    ) { onComplete(it) }
                }
            }
        }
    }

    private fun waitForBinderThenComplete(
        outcome: HotReloadOutcome,
        preReloadBinder: IBinder?,
        onComplete: (HotReloadOutcome) -> Unit,
    ) {
        binderWaitInFlight.set(true)
        mainHandler.post {
            mutableState.value = mutableState.value.copy(
                waitingBinder = true,
                binderChecked = false,
            )
        }
        binderWaitExecutor.execute {
            val ready = waitForReloadedBinderBlocking(preReloadBinder)
            mainHandler.post {
                binderWaitInFlight.set(false)
                mutableState.value = mutableState.value.copy(
                    waitingBinder = false,
                    binderChecked = ready,
                )
                onComplete(outcome)
            }
        }
    }

    private fun startBinderWaitIfNeeded() {
        if (!binderWaitInFlight.compareAndSet(false, true)) {
            return
        }
        mainHandler.post {
            mutableState.value = mutableState.value.copy(
                waitingBinder = true,
                binderChecked = false,
            )
        }
        binderWaitExecutor.execute {
            val ready = waitForBinderReadyBlocking()
            mainHandler.post {
                binderWaitInFlight.set(false)
                mutableState.value = mutableState.value.copy(
                    waitingBinder = false,
                    binderChecked = ready,
                )
            }
        }
    }

    private fun waitForBinderReadyBlocking(): Boolean {
        while (binderWaitInFlight.get()) {
            if (isHookStatusReady()) {
                return true
            }
            BinderService.waitForConnection(BINDER_POLL_INTERVAL_MS)
            sleepQuietly(HOOK_STATUS_POLL_INTERVAL_MS)
        }
        return false
    }

    // Waits until the provider publishes a binder different from the one that
    // was live before the hot reload (i.e. the reloaded module re-registered),
    // then confirms the status snapshot is available. Falls back to the plain
    // readiness check once the timeout elapses so we never block indefinitely.
    private fun waitForReloadedBinderBlocking(preReloadBinder: IBinder?): Boolean {
        val deadline = SystemClock.uptimeMillis() + HOT_RELOAD_BINDER_TIMEOUT_MS
        while (binderWaitInFlight.get()) {
            val current = currentProviderBinder()
            val binderRefreshed = current != null &&
                current.isBinderAlive &&
                current !== preReloadBinder
            if (binderRefreshed && isHookStatusReady()) {
                return true
            }
            if (SystemClock.uptimeMillis() >= deadline) {
                // Timeout: fall back to the plain readiness check so a missing
                // re-registration (or an unchanged binder) still resolves.
                return isHookStatusReady()
            }
            BinderService.waitForConnection(BINDER_POLL_INTERVAL_MS)
            sleepQuietly(HOOK_STATUS_POLL_INTERVAL_MS)
        }
        return false
    }

    private fun currentProviderBinder(): IBinder? {
        return runCatching { CirnoBinderProvider.getHookService()?.asBinder() }.getOrNull()
    }

    private fun isHookStatusReady(): Boolean {
        return HookStatusRepository.loadHookStatusSnapshot().statusBinderAvailable
    }

    private fun sleepQuietly(delayMs: Long) {
        try {
            Thread.sleep(delayMs)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
    }

    private fun isReloadableTarget(target: HookedTarget): Boolean {
        return target.state == HookedTarget.State.STALE ||
            target.state == HookedTarget.State.UP_TO_DATE ||
            target.state == HookedTarget.State.FAILED
    }

    private fun formatHotReloadResult(target: HookedTarget, result: HotReloadResult): String {
        val message = result.message
        return if (message.isNullOrBlank()) {
            "${formatTarget(target)}: ${result.status}"
        } else {
            "${formatTarget(target)}: ${result.status} - $message"
        }
    }

    fun captureDiagnosticSnapshot(): XposedDiagnosticSnapshot {
        val status = mutableState.value
        val service = currentService
        if (service == null) {
            return XposedDiagnosticSnapshot(
                active = status.active,
                frameworkName = status.frameworkName,
                frameworkVersion = status.frameworkVersion,
                frameworkVersionCode = null,
                apiVersion = status.apiVersion,
                frameworkProperties = null,
                frameworkPropertyFlags = emptyList(),
                scope = status.scope,
                missingRequiredScopes = status.missingRequiredScopes,
                supportsXposedApi = status.supportsXposedApi,
                supportsHotReload = status.supportsHotReload,
                runningTargetsSupported = status.supportsHotReload,
                runningTargets = null,
                runningTargetsError = if (status.active) "XposedService reference unavailable" else null,
            )
        }

        val apiVersion = runCatching { service.apiVersion }.getOrDefault(status.apiVersion)
        val frameworkName = runCatching { service.frameworkName }.getOrDefault(status.frameworkName)
        val frameworkVersion = runCatching { service.frameworkVersion }.getOrDefault(status.frameworkVersion)
        val frameworkVersionCode = runCatching { service.frameworkVersionCode }.getOrNull()
        val frameworkProperties = runCatching { service.frameworkProperties }.getOrNull()
        val scope = runCatching { service.scope }.getOrDefault(status.scope)
        val missingRequiredScopes = REQUIRED_SCOPES.filterNot { it in scope }
        val supportsHotReload = apiVersion >= API_HOT_RELOAD

        var runningTargets: List<RunningTargetInfo>? = null
        var runningTargetsError: String? = null
        if (supportsHotReload) {
            runCatching {
                service.runningTargets.map { target ->
                    RunningTargetInfo(
                        processName = target.processName,
                        uid = target.uid,
                        pid = target.pid,
                        state = target.state.name,
                        loadedVersionCode = target.loadedVersionCode,
                    )
                }
            }.onSuccess {
                runningTargets = it
            }.onFailure { throwable ->
                runningTargetsError = throwable.message ?: throwable.javaClass.simpleName
            }
        }

        return XposedDiagnosticSnapshot(
            active = true,
            frameworkName = frameworkName,
            frameworkVersion = frameworkVersion,
            frameworkVersionCode = frameworkVersionCode,
            apiVersion = apiVersion,
            frameworkProperties = frameworkProperties,
            frameworkPropertyFlags = frameworkProperties?.let(::parseXposedFrameworkPropertyFlags) ?: emptyList(),
            scope = scope,
            missingRequiredScopes = missingRequiredScopes,
            supportsXposedApi = apiVersion >= API_MIN_SUPPORTED,
            supportsHotReload = supportsHotReload,
            runningTargetsSupported = supportsHotReload,
            runningTargets = runningTargets,
            runningTargetsError = runningTargetsError,
        )
    }

    private fun formatTarget(target: HookedTarget): String {
        return "${target.processName} (pid=${target.pid}, state=${target.state})"
    }
}

internal fun parseXposedFrameworkPropertyFlags(properties: Long): List<String> = buildList {
    if ((properties and XposedService.PROP_CAP_SYSTEM) != 0L) add("PROP_CAP_SYSTEM")
    if ((properties and XposedService.PROP_CAP_REMOTE) != 0L) add("PROP_CAP_REMOTE")
    if ((properties and XposedService.PROP_RT_API_PROTECTION) != 0L) add("PROP_RT_API_PROTECTION")
}

data class ModuleStatus(
    val active: Boolean = false,
    val frameworkName: String = "",
    val frameworkVersion: String = "",
    val apiVersion: Int = 0,
    val scope: List<String> = emptyList(),
    val waitingBinder: Boolean = false,
    val binderChecked: Boolean = false,
) {
    val supportsXposedApi: Boolean get() = !active || apiVersion >= API_MIN_SUPPORTED
    val missingRequiredScopes: List<String> get() = if (active) REQUIRED_SCOPES.filterNot { it in scope } else emptyList()
    val supportsHotReload: Boolean get() = apiVersion >= API_HOT_RELOAD
}

data class HotReloadOutcome(
    val supported: Boolean = true,
    val targetCount: Int = 0,
    val results: List<String> = emptyList(),
    val error: String? = null,
)

data class RunningTargetInfo(
    val processName: String,
    val uid: Int,
    val pid: Int,
    val state: String,
    val loadedVersionCode: Long,
)

data class XposedDiagnosticSnapshot(
    val active: Boolean,
    val frameworkName: String,
    val frameworkVersion: String,
    val frameworkVersionCode: Long?,
    val apiVersion: Int,
    val frameworkProperties: Long?,
    val frameworkPropertyFlags: List<String>,
    val scope: List<String>,
    val missingRequiredScopes: List<String>,
    val supportsXposedApi: Boolean,
    val supportsHotReload: Boolean,
    val runningTargetsSupported: Boolean,
    val runningTargets: List<RunningTargetInfo>?,
    val runningTargetsError: String? = null,
)
