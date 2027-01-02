package io.github.adkimsm.cirno.rekernel;

import static org.sakion.rekernel.ReKernel.Callback.BINDER_FREE_BUFFER_FULL;
import static org.sakion.rekernel.ReKernel.Callback.BINDER_ONEWAY_SPAM_SUSPECT;
import static org.sakion.rekernel.ReKernel.Callback.BINDER_REPLY;
import static org.sakion.rekernel.ReKernel.Callback.BINDER_TRANSACTION;

import android.os.Process;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.StringJoiner;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.IntPredicate;

import io.github.adkimsm.cirno.GlobalVars;
import io.github.adkimsm.cirno.configs.checkers.AppConfigs;
import io.github.adkimsm.cirno.entity.AppRecord;
import io.github.adkimsm.cirno.log.Log;
import io.github.adkimsm.cirno.services.AppService;
import io.github.adkimsm.cirno.services.FreezerService;
import io.github.adkimsm.cirno.services.MonitorBinderHub;
import io.github.adkimsm.cirno.services.ProcessService;
import io.github.adkimsm.cirno.services.StatusBinderHub;
import io.github.adkimsm.cirno.threads.Handlers;
import io.github.adkimsm.cirno.utils.StringUtils;
import io.github.adkimsm.cirno.virtuals.ProcessRecord;

public class ReKernel {
    private static final long TEMP_UNFREEZE_INTERVAL_MS = 3000L;
    private static final String AVAILABLE_REKERNEL = "available_rekernel";
    private static final String REKERNEL_KERNEL = "kernel";
    private static final String REKERNEL_X = "x";
    private static final String REKERNEL_EBPF = "ebpf";
    private static volatile org.sakion.rekernel.ReKernel.Callback.Category currentCategory = null;
    private static volatile int lastNetlinkUnit = -1;
    private static final Set<Integer> monitoredNetUids = ConcurrentHashMap.newKeySet();

    public static int getLastNetlinkUnit() {
        return lastNetlinkUnit;
    }

    public static void setLastNetlinkUnit(int unit) {
        if (unit >= 22 && unit <= 26)
            lastNetlinkUnit = unit;
        else if (unit < 0)
            lastNetlinkUnit = -1;
    }

    public static boolean isRunning() {
        if (currentCategory == org.sakion.rekernel.ReKernel.Callback.Category.eBPF)
            return org.sakion.rekernel.ReKernel.eBPFisRunning();

        if (currentCategory == org.sakion.rekernel.ReKernel.Callback.Category.ReKernelX)
            return org.sakion.rekernel.ReKernel.xIsRunning();

        if (currentCategory == org.sakion.rekernel.ReKernel.Callback.Category.Generic
                || currentCategory == org.sakion.rekernel.ReKernel.Callback.Category.Legacy)
            return org.sakion.rekernel.ReKernel.isRunning();

        return org.sakion.rekernel.ReKernel.isRunning()
                || org.sakion.rekernel.ReKernel.xIsRunning()
                || org.sakion.rekernel.ReKernel.eBPFisRunning();
    }

    public static boolean monitorNet(int uid) {
        boolean ok;
        if (currentCategory == org.sakion.rekernel.ReKernel.Callback.Category.eBPF)
            ok = org.sakion.rekernel.ReKernel.eBPFaddMonitorNet(uid);
        else if (currentCategory == org.sakion.rekernel.ReKernel.Callback.Category.ReKernelX)
            ok = org.sakion.rekernel.ReKernel.xAddMonitorNet(uid);
        else
            ok = org.sakion.rekernel.ReKernel.addMonitorNet(uid);
        if (ok) {
            monitoredNetUids.add(uid);
        }
        return ok;
    }

    public static boolean delMonitorNet(int uid) {
        boolean ok;
        if (currentCategory == org.sakion.rekernel.ReKernel.Callback.Category.eBPF)
            ok = org.sakion.rekernel.ReKernel.eBPFdelMonitorNet(uid);
        else if (currentCategory == org.sakion.rekernel.ReKernel.Callback.Category.ReKernelX)
            ok = org.sakion.rekernel.ReKernel.xDelMonitorNet(uid);
        else
            ok = org.sakion.rekernel.ReKernel.delMonitorNet(uid);
        if (ok) {
            monitoredNetUids.remove(uid);
        }
        return ok;
    }

    public static void stop() {
        try {
            org.sakion.rekernel.ReKernel.unregisterListener();
        } catch (Throwable ignored) {
        }
        try {
            org.sakion.rekernel.ReKernel.xUnregisterListener();
        } catch (Throwable ignored) {
        }
        try {
            org.sakion.rekernel.ReKernel.eBPFunregisterListener();
        } catch (Throwable ignored) {
        }
        try {
            org.sakion.rekernel.ReKernel.shutdown();
        } catch (Throwable ignored) {
        }
        currentCategory = null;
        monitoredNetUids.clear();
    }

    public static void start(ClassLoader classLoader, Runnable onConnected) {
        startKernel(classLoader, onConnected, null);
    }

    public static void start(ClassLoader classLoader, Runnable onConnected, Runnable onFailed) {
        startKernel(classLoader, onConnected, onFailed);
    }

    public static void startKernel(ClassLoader classLoader, Runnable onConnected) {
        startKernel(classLoader, onConnected, null);
    }

    public static synchronized void startKernel(ClassLoader classLoader, Runnable onConnected, Runnable onFailed) {
        if (isAlreadyRunning()) {
            Log.i("ReKernel Kernel已在运行, 跳过重复启动");
            if (onConnected != null) {
                onConnected.run();
            }
            return;
        }

        int configuredUnit = GlobalVars.globalSettings != null
                ? GlobalVars.globalSettings.netlinkUnit : -1;
        int cachedUnit = lastNetlinkUnit;

        int chooseNetlinkUnit;
        boolean searchNetlinkUnit;
        if (cachedUnit >= 22 && cachedUnit <= 26) {
            chooseNetlinkUnit = cachedUnit;
            searchNetlinkUnit = false;
        } else if (configuredUnit >= 22 && configuredUnit <= 26) {
            chooseNetlinkUnit = configuredUnit;
            searchNetlinkUnit = false;
        } else {
            chooseNetlinkUnit = configuredUnit;
            searchNetlinkUnit = true;
        }

        AdapterCallback callback = new AdapterCallback();
        int result = org.sakion.rekernel.ReKernel.registerListener(
                callback,
                searchNetlinkUnit,
                chooseNetlinkUnit
        );

        if (result == -1) {
            String error = org.sakion.rekernel.ReKernel.lastError;
            Log.w("ReKernel Kernel连接失败" + (error != null ? ": " + error : ""));
            if (onFailed != null) onFailed.run();
            return;
        }

        currentCategory = result == 0
                ? org.sakion.rekernel.ReKernel.Callback.Category.Generic
                : org.sakion.rekernel.ReKernel.Callback.Category.Legacy;
        String version = org.sakion.rekernel.ReKernel.getVersion();
        Log.i("ReKernel已连接, protocol=" + (result == 0 ? "Generic" : "Legacy#" + result)
                + (version != null ? ", version=" + version : ""));
        if (result > 0)
            lastNetlinkUnit = result;
        addAvailableReKernel(REKERNEL_KERNEL);
        callback.setHookType(kernelHookTypeLabel(version));
        if (onConnected != null) onConnected.run();

        restoreMonitorNetApps();
    }

    public static void startReKernelX(ClassLoader classLoader, Runnable onConnected) {
        startReKernelX(classLoader, onConnected, null);
    }

    public static synchronized void startReKernelX(ClassLoader classLoader, Runnable onConnected, Runnable onFailed) {
        if (isAlreadyRunning()) {
            Log.i("ReKernel-X已在运行, 跳过重复启动");
            if (onConnected != null) {
                onConnected.run();
            }
            return;
        }

        AdapterCallback callback = new AdapterCallback();
        boolean connected = org.sakion.rekernel.ReKernel.xRegisterListener(callback);

        if (!connected) {
            String error = org.sakion.rekernel.ReKernel.lastError;
            Log.w("ReKernel-X连接失败" + (error != null ? ": " + error : ""));
            if (onFailed != null) onFailed.run();
            return;
        }

        currentCategory = org.sakion.rekernel.ReKernel.Callback.Category.ReKernelX;
        String family = org.sakion.rekernel.ReKernel.xGetFamilyName();
        Log.i("ReKernel-X已连接" + (family != null ? ", family=" + family : ""));
        addAvailableReKernel(REKERNEL_X);
        callback.setHookType("ReKernel-X");
        if (onConnected != null) onConnected.run();

        restoreMonitorNetApps();
    }

    public static void startEbpf(ClassLoader classLoader, Runnable onConnected) {
        startEbpf(classLoader, onConnected, null);
    }

    public static synchronized void startEbpf(ClassLoader classLoader, Runnable onConnected, Runnable onFailed) {
        if (isAlreadyRunning()) {
            Log.i("ReKernel eBPF已在运行, 跳过重复启动");
            if (onConnected != null) {
                onConnected.run();
            }
            return;
        }

        AdapterCallback callback = new AdapterCallback();
        boolean connected = org.sakion.rekernel.ReKernel.eBPFregisterListener(callback);

        if (!connected) {
            String error = org.sakion.rekernel.ReKernel.lastError;
            Log.w("ReKernel eBPF连接失败" + (error != null ? ": " + error : ""));
            if (onFailed != null) onFailed.run();
            return;
        }

        currentCategory = org.sakion.rekernel.ReKernel.Callback.Category.eBPF;
        String version = org.sakion.rekernel.ReKernel.eBPFgetVersion();
        Log.i("ReKernel已连接, protocol=eBPF" + (version != null ? ", version=" + version : ""));
        addAvailableReKernel(REKERNEL_EBPF);
        callback.setHookType("Re-Kernel eBPF");
        if (onConnected != null) onConnected.run();

        restoreMonitorNetApps();
    }

    private static boolean isAlreadyRunning() {
        if (currentCategory != null) {
            return true;
        }
        return org.sakion.rekernel.ReKernel.isRunning()
                || org.sakion.rekernel.ReKernel.xIsRunning()
                || org.sakion.rekernel.ReKernel.eBPFisRunning();
    }

    public static void probeAvailableReKernel() {
        int netlinkUnit = GlobalVars.globalSettings != null
                ? GlobalVars.globalSettings.netlinkUnit : -1;
        String value = org.sakion.rekernel.ReKernel.probeAvailability(netlinkUnit);
        io.github.adkimsm.cirno.services.StatusBinderHub.setSignal(AVAILABLE_REKERNEL, value);
    }

    public static void syncMonitorNetApps() {
        if (!isRunning()) {
            return;
        }
        Handlers.postRekernel(ReKernel::syncMonitorNetAppsOnHandler);
    }

    private static void restoreMonitorNetApps() {
        Handlers.postRekernelDelayed(ReKernel::syncMonitorNetAppsOnHandler, 10_000L);
    }

    private static void syncMonitorNetAppsOnHandler() {
        if (!isRunning()) {
            return;
        }
        Set<String> apps = GlobalVars.applicationSettings != null
                ? GlobalVars.applicationSettings.networkMessageApps : null;
        Set<Integer> desiredUids = new HashSet<>();
        if (apps != null) {
            for (String key : new ArrayList<>(apps)) {
                if (key == null || key.isEmpty()) continue;
                String[] parts = key.split("#");
                if (parts.length < 1 || parts[0].isEmpty()) continue;
                String pkg = parts[0];
                int userId = parts.length > 1 ? StringUtils.StringToInteger(parts[1]) : 0;
                AppRecord record = AppService.get(pkg, userId);
                if (record != null) {
                    desiredUids.add(record.getUid());
                }
            }
        }
        reconcileMonitoredUids(monitoredNetUids, desiredUids, ReKernel::monitorNet, ReKernel::delMonitorNet);
    }

    static void reconcileMonitoredUids(
            Set<Integer> monitored,
            Set<Integer> desired,
            IntPredicate addMonitor,
            IntPredicate delMonitor) {
        for (int uid : desired) {
            if (!monitored.contains(uid)) {
                addMonitor.test(uid);
            }
        }
        for (int uid : new ArrayList<>(monitored)) {
            if (!desired.contains(uid)) {
                delMonitor.test(uid);
            }
        }
    }

    private static void addAvailableReKernel(String type) {
        String current = io.github.adkimsm.cirno.services.StatusBinderHub.getSignal(AVAILABLE_REKERNEL);
        boolean hasKernel = hasAvailableReKernel(current, REKERNEL_KERNEL) || "1".equals(current);
        boolean hasX = hasAvailableReKernel(current, REKERNEL_X);
        boolean hasEbpf = hasAvailableReKernel(current, REKERNEL_EBPF) || "1".equals(current);
        if (REKERNEL_KERNEL.equals(type)) {
            hasKernel = true;
        } else if (REKERNEL_X.equals(type)) {
            hasX = true;
        } else if (REKERNEL_EBPF.equals(type)) {
            hasEbpf = true;
        }
        setAvailableReKernel(hasKernel, hasX, hasEbpf);
    }

    private static void removeAvailableReKernel(String type) {
        String current = io.github.adkimsm.cirno.services.StatusBinderHub.getSignal(AVAILABLE_REKERNEL);
        boolean hasKernel = hasAvailableReKernel(current, REKERNEL_KERNEL) || "1".equals(current);
        boolean hasX = hasAvailableReKernel(current, REKERNEL_X);
        boolean hasEbpf = hasAvailableReKernel(current, REKERNEL_EBPF) || "1".equals(current);
        if (REKERNEL_KERNEL.equals(type)) {
            hasKernel = false;
        } else if (REKERNEL_X.equals(type)) {
            hasX = false;
        } else if (REKERNEL_EBPF.equals(type)) {
            hasEbpf = false;
        }
        setAvailableReKernel(hasKernel, hasX, hasEbpf);
    }

    private static boolean hasAvailableReKernel(String value, String type) {
        if (value == null || value.isEmpty() || "0".equals(value)) {
            return false;
        }
        String[] parts = value.split(",");
        for (String part : parts) {
            if (type.equals(part.trim())) {
                return true;
            }
        }
        return false;
    }

    private static void setAvailableReKernel(boolean hasKernel, boolean hasX, boolean hasEbpf) {
        StringJoiner joiner = new StringJoiner(",");
        if (hasKernel) {
            joiner.add(REKERNEL_KERNEL);
        }
        if (hasX) {
            joiner.add(REKERNEL_X);
        }
        if (hasEbpf) {
            joiner.add(REKERNEL_EBPF);
        }
        String value = joiner.length() > 0 ? joiner.toString() : "0";
        io.github.adkimsm.cirno.services.StatusBinderHub.setSignal(AVAILABLE_REKERNEL, value);
    }

    private static String backendTag() {
        return currentCategory == org.sakion.rekernel.ReKernel.Callback.Category.ReKernelX
                ? "ReKernel-X"
                : "ReKernel";
    }

    static String kernelHookTypeLabel(String version) {
        return version != null && version.endsWith("-rust")
                ? "Re-Kernel Kernel (Rust Binder)" : "Re-Kernel Kernel";
    }

    static boolean isKillSignal(int signal) {
        return signal == Process.SIGNAL_KILL;
    }

    static String binderWakeReason(int type, boolean oneway) {
        return switch (type) {
            case BINDER_TRANSACTION -> oneway ? null : "SYNC/TRANSACTION";
            case BINDER_REPLY -> oneway ? null : "SYNC/REPLY";
            case BINDER_FREE_BUFFER_FULL -> "ASYNC/FREE_BUFFER_FULL";
            case BINDER_ONEWAY_SPAM_SUSPECT -> "ASYNC/ONEWAY_SPAM_SUSPECT";
            default -> null;
        };
    }

    private static class AdapterCallback implements org.sakion.rekernel.ReKernel.Callback {
        private volatile String hookType;

        void setHookType(String label) {
            hookType = label;
            StatusBinderHub.setSignal(StatusBinderHub.SIGNAL_HOOK_TYPE, label);
        }

        @Override
        public void binder(int type, boolean oneway, int fromUid, int fromPid,
                           int targetUid, int targetPid, String rpcName, int code) {
            try {
                String reason = binderWakeReason(type, oneway);
                if (reason == null)
                    return;

                List<AppRecord> appRecords = AppService.getByUid(targetUid);
                if (appRecords.isEmpty())
                    return;
                String tag = backendTag();
                for (AppRecord appRecord : appRecords) {
                    if (appRecord == null)
                        continue;
                    FreezerService.temporaryUnfreezeIfNeed(appRecord,
                            tag + " Binder/" + reason,
                            TEMP_UNFREEZE_INTERVAL_MS);
                }
            } catch (Exception e) {
                Log.e(backendTag() + " Binder事件处理失败", e);
            }
        }

        @Override
        public void signal(int signal, int killerUid, int killerPid,
                           int targetUid, int targetPid) {
            try {
                if (targetPid <= 0)
                    return;
                ProcessRecord processRecord = ProcessService.getProcessRecordByPid(targetPid);
                if (processRecord == null)
                    return;
                if (isKillSignal(signal)) {
                    if (ProcessService.removeProcessRecordWithoutThaw(processRecord,
                            backendTag() + " Signal(signal=" + signal + ")") != null) {
                        MonitorBinderHub.onProcessRemoved(targetPid);
                    }
                } else {
                    FreezerService.temporaryUnfreezeIfNeed(processRecord.getAppRecord(),
                            backendTag() + " Signal(signal=" + signal + ")",
                            TEMP_UNFREEZE_INTERVAL_MS);
                }
            } catch (Exception e) {
                Log.e(backendTag() + " Signal事件处理失败", e);
            }
        }

        @Override
        public void network(int proto, int targetUid, int dataLen) {
            try {
                String protoName = switch (proto) {
                    case PROTO_IPV4 -> "ipv4";
                    case PROTO_IPV6 -> "ipv6";
                    default -> "unknown";
                };

                List<AppRecord> appRecords = AppService.getByUid(targetUid);
                if (appRecords.isEmpty())
                    return;
                String tag = backendTag();
                for (AppRecord appRecord : appRecords) {
                    if (appRecord == null)
                        continue;

                    boolean networkMessageAllowed = AppConfigs.isNetworkMessageAllowed(
                            appRecord.getPackageName(),
                            appRecord.getUserId()
                    );
                    if (!networkMessageAllowed)
                        continue;

                    FreezerService.temporaryUnfreezeIfNeed(appRecord,
                            tag + " 网络/" + protoName,
                            TEMP_UNFREEZE_INTERVAL_MS);
                }
            } catch (Exception e) {
                Log.e(backendTag() + " Network事件处理失败", e);
            }
        }

        @Override
        public void disconnected(Category category) {
            boolean wasActive = currentCategory == category;
            if (wasActive) {
                currentCategory = null;
                monitoredNetUids.clear();
            }
            Log.w("ReKernel连接已断开, protocol=" + category);
            if (category == Category.eBPF) {
                removeAvailableReKernel(REKERNEL_EBPF);
            } else if (category == Category.ReKernelX) {
                removeAvailableReKernel(REKERNEL_X);
            } else if (category == Category.Generic || category == Category.Legacy) {
                removeAvailableReKernel(REKERNEL_KERNEL);
            }
            if (wasActive) {
                if (StatusBinderHub.getSignal(StatusBinderHub.SIGNAL_HOOK_TYPE).equals(hookType)) {
                    StatusBinderHub.setSignal(StatusBinderHub.SIGNAL_HOOK_TYPE, "");
                }
                MonitorBinderHub.ensureBinderRegistered("rekernel disconnected");
            }
        }

        @Override
        public void exception(Exception exception) {
            Log.e(backendTag() + "异常", exception);
        }
    }
}
