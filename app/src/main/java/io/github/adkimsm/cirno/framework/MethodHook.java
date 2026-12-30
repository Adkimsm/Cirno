package io.github.adkimsm.cirno.framework;

import android.os.Build;

import java.lang.reflect.Executable;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import io.github.libxposed.api.XposedInterface;
import io.github.adkimsm.cirno.log.Log;
import io.github.adkimsm.cirno.reflect.CakeHooker;

public abstract class MethodHook {
    protected static final int ANY_VERSION = -1;
    protected final ClassLoader classLoader;

    private final int auditId = HookAuditStore.nextHookId();
    private final Object stateLock = new Object();
    private final List<XposedInterface.HookHandle> handles = new ArrayList<>();
    private final Set<Object> activeTargets = new HashSet<>();
    private boolean installed;
    private boolean closed;
    private volatile boolean hooked;

    public MethodHook(ClassLoader classLoader) {
        this.classLoader = classLoader;
    }

    public final void install() {
        synchronized (stateLock) {
            if (installed)
                return;
            if (closed) {
                Log.w(getClass().getSimpleName() + " 已卸载，忽略重复 install");
                return;
            }
            installed = true;
        }

        int minVersion = getMinVersion();
        if (minVersion != ANY_VERSION && Build.VERSION.SDK_INT < minVersion) {
            Log.d(getClass().getSimpleName() + " 跳过: SDK " + Build.VERSION.SDK_INT + " < " + minVersion);
            return;
        }

        HookTarget[] targets;
        String hookClass = getClass().getSimpleName();
        try {
            targets = getTargets();
        } catch (Throwable throwable) {
            HookAuditStore.recordFailed(auditId, hookClass, hookClass, null,
                    "get_targets", HookAuditStore.formatThrowable(throwable), isIgnoreError());
            reportError(hookClass + " getTargets 失败", throwable);
            return;
        }

        if (targets == null || targets.length == 0) {
            Log.d(hookClass + " 没有可安装目标");
            return;
        }

        List<XposedInterface.HookHandle> installedHandles = new ArrayList<>();
        List<HookedEntry> installedEntries = new ArrayList<>();
        InstallPolicy policy = getInstallPolicy();
        List<String> pendingNotFound = policy == InstallPolicy.FIRST_SUCCESS ? new ArrayList<>() : null;
        for (HookTarget target : targets) {
            if (target == null)
                continue;
            int before = installedHandles.size();
            installTarget(target, installedHandles, installedEntries, pendingNotFound);
            if (policy == InstallPolicy.FIRST_SUCCESS && installedHandles.size() > before)
                break;
        }

        boolean accepted;
        synchronized (stateLock) {
            accepted = !closed;
            if (accepted) {
                handles.addAll(installedHandles);
                hooked = !handles.isEmpty();
            }
        }

        if (!accepted) {
            releaseHandles(installedHandles);
            return;
        }

        for (HookedEntry entry : installedEntries) {
            HookAuditStore.recordHooked(auditId, hookClass, entry.target, entry.signature, false);
        }

        if (!hooked) {
            if (pendingNotFound != null) {
                for (String missingTarget : pendingNotFound) {
                    HookAuditStore.recordFailed(auditId, hookClass, missingTarget, null,
                            "not_found", "target not found", isIgnoreError());
                }
            }
            if (!isIgnoreError())
                Log.e(hookClass + " 没有成功安装任何目标");
            return;
        }

        if (isActive()) {
            try {
                onHooked();
            } catch (Throwable throwable) {
                reportError(getClass().getSimpleName() + " onHooked 失败", throwable);
            }
        }
    }

    public final void unhook() {
        List<XposedInterface.HookHandle> snapshot;
        synchronized (stateLock) {
            if (closed)
                return;
            closed = true;
            snapshot = new ArrayList<>(handles);
            handles.clear();
            activeTargets.clear();
            hooked = false;
        }

        if (!snapshot.isEmpty()) {
            HookAuditStore.recordUnhooked(auditId);
        }

        try {
            onUnhooked();
        } catch (Throwable throwable) {
            reportError(getClass().getSimpleName() + " onUnhooked 失败", throwable);
        }

        if (unhookInReverseOrder()) java.util.Collections.reverse(snapshot);
        releaseHandles(snapshot);
    }

    public final boolean isHooked() {
        return hooked;
    }

    protected final int getInstalledHandleCount() {
        synchronized (stateLock) {
            return handles.size();
        }
    }

    protected final boolean isExecutableHooked(Executable executable) {
        if (executable == null) return false;
        synchronized (stateLock) {
            for (var handle : handles) {
                if (executable.equals(handle.getExecutable())) return true;
            }
            return false;
        }
    }

    void addHandleForTest(XposedInterface.HookHandle handle) {
        synchronized (stateLock) {
            handles.add(handle);
        }
    }

    public final boolean isOperational() {
        return isHooked() && isReady();
    }

    protected boolean isReady() {
        return true;
    }

    protected final boolean isActive() {
        synchronized (stateLock) {
            return installed && !closed;
        }
    }

    protected final boolean isTargetHooked(Object key) {
        synchronized (stateLock) {
            return activeTargets.contains(key);
        }
    }

    protected final XposedInterface.HookHandle registerHook(Object key, Executable executable,
                                                            CakeHooker.Callback callback) {
        return registerHook(key, executable, callback, null);
    }

    protected final XposedInterface.HookHandle registerHook(Object key, Executable executable,
            CakeHooker.Callback callback, XposedInterface.ExceptionMode exceptionMode) {
        if (key == null || executable == null || callback == null)
            return null;

        synchronized (stateLock) {
            if (closed || activeTargets.contains(key))
                return null;
            activeTargets.add(key);
        }

        XposedInterface.HookHandle handle = null;
        try {
            executable.setAccessible(true);
            handle = exceptionMode == null ? CakeHooker.hook(executable, callback)
                    : CakeHooker.hook(executable, (CakeHooker.ReplacementCallback) callback, exceptionMode);
        } catch (Throwable throwable) {
            HookAuditStore.recordFailed(auditId, getClass().getSimpleName(),
                    HookAuditStore.formatTargetLabel(executable),
                    HookAuditStore.formatExecutable(executable),
                    "dynamic_register", HookAuditStore.formatThrowable(throwable), isIgnoreError());
            reportError(getClass().getSimpleName() + " 动态注册失败: " + executable, throwable);
        }

        boolean release = false;
        boolean recorded = false;
        synchronized (stateLock) {
            if (handle == null || closed) {
                activeTargets.remove(key);
                release = handle != null;
            } else {
                handles.add(handle);
                hooked = true;
                recorded = true;
            }
        }

        if (recorded) {
            HookAuditStore.recordHooked(auditId, getClass().getSimpleName(),
                    HookAuditStore.formatTargetLabel(executable),
                    HookAuditStore.formatExecutable(executable), true);
        }

        if (release)
            releaseHandles(List.of(handle));
        return release ? null : handle;
    }

    protected abstract HookTarget[] getTargets() throws Throwable;

    protected InstallPolicy getInstallPolicy() {
        return InstallPolicy.ALL;
    }

    protected void onHooked() {
    }

    protected void onUnhooked() {
    }

    protected boolean unhookInReverseOrder() { return false; }

    public int getMinVersion() {
        return ANY_VERSION;
    }

    public boolean isIgnoreError() {
        return false;
    }

    private record HookedEntry(String target, String signature) {}

    private void installTarget(HookTarget target, List<XposedInterface.HookHandle> out,
                               List<HookedEntry> entriesOut, List<String> pendingNotFound) {
        String hookClass = getClass().getSimpleName();
        List<Executable> executables;
        try {
            executables = target.resolve(classLoader);
        } catch (Throwable throwable) {
            HookAuditStore.recordFailed(auditId, hookClass, target.label(), null,
                    "resolve", HookAuditStore.formatThrowable(throwable), isIgnoreError());
            reportError(hookClass + " 解析 " + target.label() + " 失败", throwable);
            return;
        }

        if (executables.isEmpty()) {
            if (pendingNotFound != null) {
                pendingNotFound.add(target.label());
            } else {
                HookAuditStore.recordFailed(auditId, hookClass, target.label(), null,
                        "not_found", "target not found", isIgnoreError());
            }
            Log.d(hookClass + " 未找到 " + target.label());
            return;
        }

        for (Executable executable : executables) {
            String signature = HookAuditStore.formatExecutable(executable);
            CakeHooker.Callback callback;
            try {
                callback = target.callbackFor(executable);
            } catch (Throwable throwable) {
                HookAuditStore.recordFailed(auditId, hookClass, target.label(), signature,
                        "callback", HookAuditStore.formatThrowable(throwable), isIgnoreError());
                reportError(hookClass + " 创建 callback 失败: " + target.label(), throwable);
                continue;
            }
            if (callback == null)
                continue;

            try {
                executable.setAccessible(true);
                out.add(CakeHooker.hook(executable, callback));
                entriesOut.add(new HookedEntry(target.label(), signature));
                Log.i(formatHookedMessage(target.label(), executable.getParameterCount()));
            } catch (Throwable throwable) {
                HookAuditStore.recordFailed(auditId, hookClass, target.label(), signature,
                        "hook", HookAuditStore.formatThrowable(throwable), isIgnoreError());
                reportError(hookClass + " hook 失败: " + executable, throwable);
            }
        }
    }

    static String formatHookedMessage(String label, int parameterCount) {
        return label + " (" + parameterCount + "参) -> 成功Hook完毕!";
    }

    private void releaseHandles(List<XposedInterface.HookHandle> releases) {
        for (XposedInterface.HookHandle handle : releases) {
            if (handle == null)
                continue;
            try {
                handle.unhook();
            } catch (Throwable throwable) {
                reportError(getClass().getSimpleName() + " 释放 hook 失败", throwable);
            }
        }
    }

    private void reportError(String message, Throwable throwable) {
        if (isIgnoreError())
            Log.d(message, throwable);
        else
            Log.e(message, throwable);
    }
}
