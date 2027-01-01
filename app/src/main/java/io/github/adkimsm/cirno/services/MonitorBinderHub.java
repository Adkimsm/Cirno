package io.github.adkimsm.cirno.services;

import android.content.pm.ActivityInfo;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ProviderInfo;
import android.content.pm.ServiceInfo;
import android.os.SystemClock;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

import com.google.gson.Gson;

import io.github.adkimsm.cirno.CommonConstants;
import io.github.adkimsm.cirno.GlobalVars;
import io.github.adkimsm.cirno.configs.checkers.AppConfigs;
import io.github.adkimsm.cirno.configs.policy.FreezeExemption;
import io.github.adkimsm.cirno.binder.CirnoBinderService;
import io.github.adkimsm.cirno.binder.HookInteractionService;
import io.github.adkimsm.cirno.entity.AppRecord;
import io.github.adkimsm.cirno.log.Log;
import io.github.adkimsm.cirno.provide.ApplicationBinderFacade;
import io.github.adkimsm.cirno.provide.FrozenStateBinderFacade;
import io.github.adkimsm.cirno.reflect.CakeReflection;
import io.github.adkimsm.cirno.threads.Handlers;
import io.github.adkimsm.cirno.utils.AccessibilityServiceData;
import io.github.adkimsm.cirno.utils.FreezeExemptionChecker;
import io.github.adkimsm.cirno.utils.PKGUtils;
import io.github.adkimsm.cirno.virtuals.ProcessRecord;

public final class MonitorBinderHub {
    private static final String REASON_UNKNOWN = "UNKNOWN";
    private static final String EMPTY_RUNNING_PROCESSES = "{\"uid\":-1,\"processes\":[]}";
    private static final Gson GSON = new Gson();
    private static volatile boolean bootCompleted = false;
    private static volatile boolean loggedSkippedBoot = false;
    private static volatile boolean loggedBinderPublished = false;
    private static final java.util.concurrent.ConcurrentHashMap<String, List<String>> PROCESS_NAME_CACHE = new java.util.concurrent.ConcurrentHashMap<>();
    private static final int PROCESS_NAME_CACHE_MAX_SIZE = 256;
    
    // System snapshot for running apps (built on demand and released when idle)
    private static volatile SystemRunningSnapshot systemSnapshot = null;
    private static volatile long lastFullScanMs = 0L;
    private static volatile long lastSnapshotReadMs = 0L;
    private static final long FULL_SCAN_INTERVAL_MS = 10000L;
    private static final long SNAPSHOT_IDLE_EVICT_MS = 30000L;
    private static final Object snapshotLock = new Object();

    private MonitorBinderHub() {
    }

    public static void setBootCompleted() {
        bootCompleted = true;
        scheduleRebroadcast();
    }

    public static boolean isBootCompleted() {
        return bootCompleted;
    }

    public static void restoreBootCompleted(boolean value) {
        bootCompleted = value;
    }

    public static void stopForHotReload() {
        Handlers.binder.removeCallbacksAndMessages(null);
        loggedBinderPublished = false;
        synchronized (snapshotLock) {
            systemSnapshot = null;
        }
        PROCESS_NAME_CACHE.clear();
    }

    public static void refreshForHotReload() {
        synchronized (snapshotLock) {
            systemSnapshot = null;
        }
        ensureBinderRegistered("hot reload");
    }

    // Inner classes for system snapshot
    private static final class SystemRunningSnapshot {
        final List<String> runningApps;
        final Map<String, List<SystemProcessInfo>> appProcesses;
        final Map<Integer, SystemProcessInfo> pidMap;

        SystemRunningSnapshot(List<String> runningApps, Map<String, List<SystemProcessInfo>> appProcesses, Map<Integer, SystemProcessInfo> pidMap) {
            this.runningApps = runningApps;
            this.appProcesses = appProcesses;
            this.pidMap = pidMap;
        }
    }

    private static final class SystemProcessInfo {
        final int pid;
        final int uid;
        final String processName;
        final boolean systemApp;
        long lastCpuTime;
        long lastTotalTime;
        float cachedCpuUsage;

        SystemProcessInfo(int pid, int uid, String processName, boolean systemApp) {
            this.pid = pid;
            this.uid = uid;
            this.processName = processName;
            this.systemApp = systemApp;
            this.lastCpuTime = 0L;
            this.lastTotalTime = 0L;
            this.cachedCpuUsage = 0f;
        }

        void updateCpuUsage(long currentTotalTime) {
            long currentProcessTime = readProcessCpuTime(pid);
            if (currentProcessTime < 0 || currentTotalTime <= 0) {
                cachedCpuUsage = 0f;
                return;
            }
            if (lastTotalTime > 0) {
                long processDelta = currentProcessTime - lastCpuTime;
                long totalDelta = currentTotalTime - lastTotalTime;
                if (totalDelta > 0) {
                    cachedCpuUsage = (float) processDelta / totalDelta * Runtime.getRuntime().availableProcessors() * 100f;
                }
            }
            lastCpuTime = currentProcessTime;
            lastTotalTime = currentTotalTime;
        }
    }

    // Serialized payload for the UI running-process dialog
    private static final class RunningProcessSnapshotPayload {
        final int uid;
        final List<RunningProcessDetail> processes;

        RunningProcessSnapshotPayload(int uid, List<RunningProcessDetail> processes) {
            this.uid = uid;
            this.processes = processes;
        }
    }

    private static final class RunningProcessDetail {
        final int pid;
        final String name;
        final boolean frozen;
        final long rssKb;
        final float cpu;

        RunningProcessDetail(int pid, String name, boolean frozen, long rssKb, float cpu) {
            this.pid = pid;
            this.name = name;
            this.frozen = frozen;
            this.rssKb = rssKb;
            this.cpu = cpu;
        }
    }

    // Build full snapshot from system
    private static SystemRunningSnapshot buildFullSystemSnapshot() {
        try {
            Object mPidsSelfLocked = ActivityManagerService.getPidsSelfLocked();
            if (mPidsSelfLocked == null) {
                Log.w("buildFullSystemSnapshot: mPidsSelfLocked is null");
                return new SystemRunningSnapshot(new ArrayList<>(), new HashMap<>(), new HashMap<>());
            }

            Map<String, Integer> appUidMap = new HashMap<>();
            Map<String, List<SystemProcessInfo>> appProcessesMap = new HashMap<>();
            Map<Integer, SystemProcessInfo> pidMap = new HashMap<>();

            synchronized (mPidsSelfLocked) {
                int size = ActivityManagerService.getPidMapSizeLocked(mPidsSelfLocked);
                for (int i = 0; i < size; i++) {
                    Object systemProcessRecord = CakeReflection.callMethod(mPidsSelfLocked, "valueAt", i);
                    if (systemProcessRecord == null) continue;

                    int pid = CakeReflection.getIntField(systemProcessRecord, "mPid");
                    if (pid <= 0) continue;

                    Object info = CakeReflection.getObjectField(systemProcessRecord, "info");
                    if (info == null) continue;

                    ApplicationInfo appInfo = (ApplicationInfo) info;
                    String packageName = appInfo.packageName;
                    if (packageName == null || packageName.isEmpty() || "android".equals(packageName)) {
                        continue;
                    }

                    int userId = CakeReflection.getIntField(systemProcessRecord, "userId");
                    int uid = CakeReflection.getIntField(systemProcessRecord, "uid");
                    String processName = (String) CakeReflection.getObjectField(systemProcessRecord, "processName");

                    if (pidMap.containsKey(pid)) {
                        continue;
                    }

                    String key = packageName + ":" + userId;
                    appUidMap.put(key, uid);

                    SystemProcessInfo processInfo = new SystemProcessInfo(pid, uid, processName, PKGUtils.isSystemApp(appInfo));
                    appProcessesMap.computeIfAbsent(key, k -> new ArrayList<>()).add(processInfo);
                    pidMap.put(pid, processInfo);
                }
            }

            LinkedHashSet<String> runningAppSet = new LinkedHashSet<>();
            for (Map.Entry<String, Integer> entry : appUidMap.entrySet()) {
                runningAppSet.add(entry.getKey() + ":" + entry.getValue());
            }

            lastFullScanMs = SystemClock.uptimeMillis();
            return new SystemRunningSnapshot(new ArrayList<>(runningAppSet), appProcessesMap, pidMap);
        } catch (Throwable e) {
            Log.w("buildFullSystemSnapshot failed", e);
            return new SystemRunningSnapshot(new ArrayList<>(), new HashMap<>(), new HashMap<>());
        }
    }

    // Incremental add process
    public static void onProcessAdded(Object systemProcessRecord) {
        if (systemProcessRecord == null) return;

        synchronized (snapshotLock) {
            SystemRunningSnapshot snapshot = systemSnapshot;
            if (snapshot == null) {
                return;
            }
            if (SystemClock.uptimeMillis() - lastSnapshotReadMs > SNAPSHOT_IDLE_EVICT_MS) {
                systemSnapshot = null;
                return;
            }

            try {
                int pid = CakeReflection.getIntField(systemProcessRecord, "mPid");
                if (pid <= 0) return;

                Object info = CakeReflection.getObjectField(systemProcessRecord, "info");
                if (info == null) return;

                ApplicationInfo appInfo = (ApplicationInfo) info;
                String packageName = appInfo.packageName;
                if (packageName == null || packageName.isEmpty() || "android".equals(packageName)) {
                    return;
                }

                int userId = CakeReflection.getIntField(systemProcessRecord, "userId");
                int uid = CakeReflection.getIntField(systemProcessRecord, "uid");
                String processName = (String) CakeReflection.getObjectField(systemProcessRecord, "processName");

                String key = packageName + ":" + userId;
                String appKey = key + ":" + uid;

                SystemProcessInfo processInfo = new SystemProcessInfo(pid, uid, processName, PKGUtils.isSystemApp(appInfo));
                SystemProcessInfo oldProcess = snapshot.pidMap.put(pid, processInfo);
                if (oldProcess != null) {
                    removeProcessFromSnapshot(snapshot, oldProcess);
                }
                List<SystemProcessInfo> processes = snapshot.appProcesses.get(key);
                if (processes == null) {
                    processes = new ArrayList<>();
                    snapshot.appProcesses.put(key, processes);
                }
                snapshot.runningApps.removeIf(app -> app.equals(appKey));
                snapshot.runningApps.add(appKey);
                processes.add(processInfo);

            } catch (Throwable e) {
                Log.w("onProcessAdded failed", e);
            }
        }
    }

    // Incremental remove process
    public static void onProcessRemoved(int pid) {
        synchronized (snapshotLock) {
            SystemRunningSnapshot snapshot = systemSnapshot;
            if (snapshot == null) return;
            if (SystemClock.uptimeMillis() - lastSnapshotReadMs > SNAPSHOT_IDLE_EVICT_MS) {
                systemSnapshot = null;
                return;
            }

            try {
                SystemProcessInfo removed = snapshot.pidMap.remove(pid);
                if (removed == null) {
                    return;
                }

                removeProcessFromSnapshot(snapshot, removed);
            } catch (Throwable e) {
                Log.w("onProcessRemoved failed", e);
            }
        }
    }

    private static void removeProcessFromSnapshot(SystemRunningSnapshot snapshot, SystemProcessInfo process) {
        String emptyAppKey = null;
        for (Map.Entry<String, List<SystemProcessInfo>> entry : snapshot.appProcesses.entrySet()) {
            List<SystemProcessInfo> processes = entry.getValue();
            if (processes.remove(process)) {
                if (processes.isEmpty()) {
                    emptyAppKey = entry.getKey();
                }
                break;
            }
        }
        if (emptyAppKey != null) {
            String keyToRemove = emptyAppKey;
            snapshot.appProcesses.remove(keyToRemove);
            snapshot.runningApps.removeIf(app -> app.startsWith(keyToRemove + ":"));
        }
    }

    // Get or update system snapshot
    private static SystemRunningSnapshot getOrUpdateSystemSnapshot() {
        SystemRunningSnapshot snapshot = systemSnapshot;
        long now = SystemClock.uptimeMillis();
        lastSnapshotReadMs = now;

        boolean needFullScan = snapshot == null || (now - lastFullScanMs) > FULL_SCAN_INTERVAL_MS;

        if (needFullScan) {
            synchronized (snapshotLock) {
                snapshot = systemSnapshot;
                if (snapshot == null || (now - lastFullScanMs) > FULL_SCAN_INTERVAL_MS) {
                    snapshot = buildFullSystemSnapshot();
                    systemSnapshot = snapshot;
                }
            }
        }

        return snapshot;
    }

    // Get frozen state for system app (not managed by cirno)
    private static String getSystemAppFrozenState(String packageName, int userId, long totalCpuTime) {
        SystemRunningSnapshot snapshot = getOrUpdateSystemSnapshot();
        if (snapshot == null) {
            return "NOT_FROZEN[UNKNOWN]";
        }

        String key = packageName + ":" + userId;
        List<SystemProcessInfo> processes;
        synchronized (snapshotLock) {
            processes = snapshot.appProcesses.get(key);
            if (processes == null || processes.isEmpty()) {
                return "NOT_FROZEN[UNKNOWN]";
            }
            processes = new ArrayList<>(processes);
        }

        int processCount = processes.size();
        long rss = 0L;
        float cpuUsage = 0f;
        boolean systemApp = false;

        for (SystemProcessInfo proc : processes) {
            rss += readProcessRssKb(proc.pid);
            proc.updateCpuUsage(totalCpuTime);
            cpuUsage += proc.cachedCpuUsage;
            systemApp |= proc.systemApp;
        }

        String reason = resolveUnmanagedReason(packageName, userId, systemApp);
        String cpuString = String.format(java.util.Locale.ROOT, "%.2f", cpuUsage);
        return "NOT_FROZEN[" + reason + "],PROCESS_COUNT[" + processCount + "],FROZEN_COUNT[0],RSS[" + rss + "],CPU[" + cpuString + "]";
    }

    private static String resolveUnmanagedReason(String packageName, int userId, boolean systemApp) {
        if (!AppConfigs.isBlackApp(packageName, userId)) {
            if (AccessibilityServiceData.isEnabledAccessibilityApp(packageName)) {
                return FreezeExemption.ACCESSIBILITY.reason;
            }
            if (AppConfigs.isWhiteApp(packageName, userId) || CommonConstants.isWhitelistApps(packageName)) {
                return FreezeExemption.WHITELIST.reason;
            }
            if (systemApp) {
                return FreezeExemption.SYSTEM.reason;
            }
        }
        return "NOT_MANAGED";
    }

    // Utility methods for reading process info
    private static long readProcessCpuTime(int pid) {
        if (pid <= 0) return -1;
        String path = "/proc/" + pid + "/stat";
        File file = new File(path);
        if (!file.exists() || !file.canRead()) return -1;
        try (BufferedReader reader = new BufferedReader(new FileReader(file))) {
            String line = reader.readLine();
            if (line == null) return -1;
            int rp = line.lastIndexOf(')');
            if (rp < 0 || rp + 3 >= line.length()) return -1;
            String[] tail = line.substring(rp + 2).split("\\s+");
            if (tail.length < 15) return -1;
            long utime = Long.parseLong(tail[11]);
            long stime = Long.parseLong(tail[12]);
            long cutime = Long.parseLong(tail[13]);
            long cstime = Long.parseLong(tail[14]);
            return utime + stime + cutime + cstime;
        } catch (Throwable ignored) {
        }
        return -1;
    }

    private static long readTotalCpuTime() {
        File file = new File("/proc/stat");
        if (!file.exists() || !file.canRead()) return -1;
        try (BufferedReader reader = new BufferedReader(new FileReader(file))) {
            String line = reader.readLine();
            if (line == null || !line.startsWith("cpu ")) return -1;
            String[] parts = line.split("\\s+");
            long sum = 0;
            for (int i = 1; i < parts.length; i++) {
                try {
                    sum += Long.parseLong(parts[i]);
                } catch (NumberFormatException ignored) {
                }
            }
            return sum;
        } catch (Throwable ignored) {
        }
        return -1;
    }

    private static long readProcessRssKb(int pid) {
        if (pid <= 0) return 0L;
        try {
            File file = new File("/proc/" + pid + "/status");
            if (!file.exists() || !file.canRead()) return 0L;
            try (BufferedReader reader = new BufferedReader(new FileReader(file))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    if (line.trim().startsWith("VmRSS:")) {
                        String[] parts = line.trim().split("\\s+");
                        if (parts.length >= 2) {
                            return Long.parseLong(parts[1]);
                        }
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return 0L;
    }

    private static void trimProcessNameCacheIfNeeded() {
        int size = PROCESS_NAME_CACHE.size();
        if (size < PROCESS_NAME_CACHE_MAX_SIZE) {
            return;
        }
        int removeCount = size - (PROCESS_NAME_CACHE_MAX_SIZE / 2);
        for (String key : PROCESS_NAME_CACHE.keySet()) {
            PROCESS_NAME_CACHE.remove(key);
            if (--removeCount <= 0) {
                break;
            }
        }
    }

    static final ApplicationBinderFacade applicationBinder = new ApplicationBinderFacade() {
        @Override
        public List<String> getRunningApplication() {
            SystemRunningSnapshot snapshot = getOrUpdateSystemSnapshot();
            synchronized (snapshotLock) {
                return new ArrayList<>(new LinkedHashSet<>(snapshot.runningApps));
            }
        }

        @Override
        public List<String> getProcessesForApp(String packageName, int userId) {
            if (packageName == null || packageName.isEmpty()) {
                return Collections.emptyList();
            }
            String cacheKey = packageName + "#" + userId;
            List<String> cached = PROCESS_NAME_CACHE.get(cacheKey);
            if (cached != null) {
                // 防御性拷贝，避免调用方修改污染缓存
                return new ArrayList<>(cached);
            }
            LinkedHashSet<String> processNames = new LinkedHashSet<>();
            boolean cacheable = false;
            try {
                android.content.Context context = ActivityManagerService.getContext();
                if (context != null) {
                    PackageManager pm = context.getPackageManager();
                    if (pm != null) {
                        int flags = PackageManager.GET_ACTIVITIES | PackageManager.GET_SERVICES
                                | PackageManager.GET_RECEIVERS | PackageManager.GET_PROVIDERS;
                        PackageInfo pkgInfo = (PackageInfo) CakeReflection.callMethod(
                                pm, "getPackageInfoAsUser", packageName, flags, userId);
                        if (pkgInfo == null) {
                            return new ArrayList<>(Collections.singletonList(packageName));
                        }
                        ApplicationInfo appInfo = pkgInfo.applicationInfo;
                        if (appInfo != null && appInfo.processName != null && !appInfo.processName.isEmpty()) {
                            processNames.add(appInfo.processName);
                        }
                        if (pkgInfo.activities != null) {
                            for (ActivityInfo info : pkgInfo.activities) {
                                String name = info.processName;
                                if (name != null && !name.isEmpty()) {
                                    processNames.add(name);
                                }
                            }
                        }
                        if (pkgInfo.services != null) {
                            for (ServiceInfo info : pkgInfo.services) {
                                String name = info.processName;
                                if (name != null && !name.isEmpty()) {
                                    processNames.add(name);
                                }
                            }
                        }
                        if (pkgInfo.receivers != null) {
                            for (ActivityInfo info : pkgInfo.receivers) {
                                String name = info.processName;
                                if (name != null && !name.isEmpty()) {
                                    processNames.add(name);
                                }
                            }
                        }
                        if (pkgInfo.providers != null) {
                            for (ProviderInfo info : pkgInfo.providers) {
                                String name = info.processName;
                                if (name != null && !name.isEmpty()) {
                                    processNames.add(name);
                                }
                            }
                        }
                        cacheable = !processNames.isEmpty();
                    }
                }
            } catch (Throwable e) {
                Log.w("MonitorBinder getProcessesForApp failed pkg=" + packageName + " userId=" + userId, e);
            }
            if (processNames.isEmpty()) {
                processNames.add(packageName);
            }
            List<String> result = new ArrayList<>(processNames);
            if (cacheable) {
                trimProcessNameCacheIfNeeded();
                PROCESS_NAME_CACHE.put(cacheKey, result);
            }
            return new ArrayList<>(result);
        }

        @Override
        public String getRunningProcessesForApp(String packageName, int userId) {
            if (packageName == null || packageName.isEmpty()) {
                return EMPTY_RUNNING_PROCESSES;
            }

            SystemRunningSnapshot snapshot = getOrUpdateSystemSnapshot();
            List<SystemProcessInfo> processes;
            synchronized (snapshotLock) {
                List<SystemProcessInfo> current = snapshot.appProcesses.get(packageName + ":" + userId);
                if (current == null || current.isEmpty()) {
                    return EMPTY_RUNNING_PROCESSES;
                }
                processes = new ArrayList<>(current);
            }

            Map<Integer, ProcessRecord> managedProcesses = new HashMap<>();
            AppRecord appRecord = AppService.peek(packageName, userId);
            if (appRecord != null) {
                for (ProcessRecord processRecord : appRecord.getProcessRecords()) {
                    if (processRecord != null && !processRecord.isDeathProcess()) {
                        managedProcesses.put(processRecord.getPid(), processRecord);
                    }
                }
            }

            long totalCpuTime = readTotalCpuTime();
            int uid = -1;
            List<RunningProcessDetail> details = new ArrayList<>();
            for (SystemProcessInfo process : processes) {
                if (uid < 0) {
                    uid = process.uid;
                }
                ProcessRecord processRecord = managedProcesses.get(process.pid);
                boolean frozen = processRecord != null
                        && processRecord.getRunningUid() == process.uid
                        && processRecord.isFrozen();
                process.updateCpuUsage(totalCpuTime);
                details.add(new RunningProcessDetail(
                        process.pid,
                        process.processName,
                        frozen,
                        readProcessRssKb(process.pid),
                        process.cachedCpuUsage));
            }

            return GSON.toJson(new RunningProcessSnapshotPayload(uid, details));
        }

        @Override
        public String getNetworkSpeed(String packageName, int userId) {
            if (packageName == null || packageName.isEmpty()) {
                return "{\"rx\":0,\"tx\":0}";
            }
            AppRecord appRecord = AppService.peek(packageName, userId);
            if (appRecord == null) {
                return "{\"rx\":0,\"tx\":0}";
            }
            long[] speed = NetworkSpeedMonitor.getSpeed(appRecord.getUid());
            return "{\"rx\":" + speed[0] + ",\"tx\":" + speed[1] + "}";
        }
    };

    static final FrozenStateBinderFacade frozenStateBinder = new FrozenStateBinderFacade() {
        @Override
        public String isFrozen(String packageName, int userId) {
            return getFrozenState(packageName, userId, readTotalCpuTime());
        }

        private String getFrozenState(String packageName, int userId, long totalCpuTime) {
            if (packageName == null || packageName.isEmpty()) {
                return "NOT_FROZEN[UNKNOWN]";
            }
            AppRecord appRecord = AppService.peek(packageName, userId);
            if (appRecord == null) {
                return getSystemAppFrozenState(packageName, userId, totalCpuTime);
            }
            int processCount = 0;
            int frozenCount = 0;
            long rss = 0L;
            float cpuUsage = 0f;
            SystemRunningSnapshot systemSnapshot = getOrUpdateSystemSnapshot();
            String processKey = packageName + ":" + userId;
            List<SystemProcessInfo> liveProcesses;
            synchronized (snapshotLock) {
                List<SystemProcessInfo> current = systemSnapshot.appProcesses.get(processKey);
                liveProcesses = current == null ? new ArrayList<>() : new ArrayList<>(current);
            }
            Map<Integer, ProcessRecord> managedProcesses = new HashMap<>();
            for (ProcessRecord processRecord : appRecord.getProcessRecords()) {
                if (processRecord != null && !processRecord.isDeathProcess()) {
                    managedProcesses.put(processRecord.getPid(), processRecord);
                }
            }
            for (SystemProcessInfo liveProcess : liveProcesses) {
                processCount++;
                rss += readProcessRssKb(liveProcess.pid);
                liveProcess.updateCpuUsage(totalCpuTime);
                cpuUsage += liveProcess.cachedCpuUsage;

                ProcessRecord processRecord = managedProcesses.get(liveProcess.pid);
                if (processRecord == null || processRecord.getRunningUid() != liveProcess.uid) {
                    continue;
                }
                if (processRecord.isFrozen()) {
                    frozenCount++;
                }
            }
            if (processCount <= 0) {
                return "NOT_FROZEN[UNKNOWN]";
            }
            String cpuString = String.format(java.util.Locale.ROOT, "%.2f", cpuUsage);
            if (frozenCount > 0) {
                StringBuilder sb = new StringBuilder();
                sb.append("V2(").append(frozenCount).append("/").append(processCount).append(")");
                sb.append(",RSS[").append(rss).append("]");
                sb.append(",CPU[").append(cpuString).append("]");
                return sb.toString();
            }
            FreezeExemption exemption = FreezeExemptionChecker.check(appRecord);
            String reason;
            if (exemption != null) {
                reason = exemption.reason;
            } else if (frozenCount < processCount) {
                reason = "WAITING_FROZEN";
            } else {
                reason = REASON_UNKNOWN;
            }
            return "NOT_FROZEN[" + reason + "],PROCESS_COUNT[" + processCount + "],FROZEN_COUNT[" + frozenCount + "],RSS[" + rss + "],CPU[" + cpuString + "]";
        }

        @Override
        public List<String> getFrozenStates(List<String> apps) {
            List<String> result = new ArrayList<>();
            if (apps == null) {
                return result;
            }
            long totalCpuTime = readTotalCpuTime();
            java.util.HashMap<String, String> localCache = new java.util.HashMap<>();
            for (String entry : apps) {
                if (entry == null || entry.isEmpty()) {
                    result.add("");
                    continue;
                }
                String[] parts = entry.split(":");
                if (parts.length < 2) {
                    result.add("");
                    continue;
                }
                String packageName = parts[0];
                int userId;
                try {
                    userId = Integer.parseInt(parts[1]);
                } catch (NumberFormatException e) {
                    result.add("");
                    continue;
                }
                String cacheKey = packageName + "#" + userId;
                String frozenState = localCache.get(cacheKey);
                if (frozenState == null) {
                    frozenState = getFrozenState(packageName, userId, totalCpuTime);
                    localCache.put(cacheKey, frozenState);
                }
                result.add(frozenState);
            }
            return result;
        }
    };

    public static ApplicationBinderFacade getApplicationBinderFacade() {
        return applicationBinder;
    }

    public static FrozenStateBinderFacade getFrozenStateBinderFacade() {
        return frozenStateBinder;
    }

    public static void ensureBinderRegistered() {
        ensureBinderRegistered("unspecified");
    }

    private static final String PROVIDER_AUTHORITY = "io.github.adkimsm.cirno.binder";
    private static final Object INITIAL_PUBLISH_TOKEN = new Object();
    private static final Object MANAGER_PUBLISH_TOKEN = new Object();
    private static final long[] MANAGER_PUBLISH_DELAYS_MS = new long[]{300L, 1000L, 2500L};

    public static boolean hasPublishedOnce() {
        return loggedBinderPublished;
    }

    public static void ensureInitialBinderRegistered() {
        if (!bootCompleted || loggedBinderPublished) {
            return;
        }
        Handlers.binder.removeCallbacksAndMessages(INITIAL_PUBLISH_TOKEN);
        Handlers.binder.postDelayed(() -> {
            if (!loggedBinderPublished) {
                publishToProvider("initial publish");
            }
        }, INITIAL_PUBLISH_TOKEN, 0L);
    }

    public static void onManagerProcessStarted() {
        if (!bootCompleted) {
            return;
        }
        Handlers.binder.removeCallbacksAndMessages(MANAGER_PUBLISH_TOKEN);
        for (long delayMs : MANAGER_PUBLISH_DELAYS_MS) {
            Handlers.binder.postDelayed(() -> {
                if (isManagerProcessTracked()) {
                    publishToProvider("manager process started");
                }
            }, MANAGER_PUBLISH_TOKEN, delayMs);
        }
    }

    public static void cancelPendingManagerPublish() {
        Handlers.binder.removeCallbacksAndMessages(MANAGER_PUBLISH_TOKEN);
    }

    private static boolean isManagerProcessTracked() {
        AppRecord manager = AppService.peek(GlobalVars.PACKAGE_NAME, 0);
        return manager != null && !manager.getProcessRecords().isEmpty();
    }

    public static void ensureBinderRegistered(String reason) {
        if (!bootCompleted) {
            if (!loggedSkippedBoot) {
                Log.d("MonitorBinderHub: ensureBinderRegistered skipped - boot not completed");
                loggedSkippedBoot = true;
            }
            return;
        }
        Handlers.binder.post(() -> publishToProvider(reason));
    }

    private static void publishToProvider(String reason) {
        try {
            android.content.Context context = ActivityManagerService.getContext();
            if (context == null) {
                return;
            }
            if (context.getPackageManager().resolveContentProvider(PROVIDER_AUTHORITY, 0) == null) {
                return;
            }
            android.os.Bundle args = new android.os.Bundle();
            args.putBinder("hook_service", CirnoBinderService.getService().asBinder());
            try {
                HookInteractionService.appendPublication(context, args);
            } catch (Throwable e) {
                Log.w("Interaction channel publication unavailable", e);
            }
            String snapshot = StatusBinderHub.statusBinder.getStatusSnapshot();
            if (snapshot != null && !snapshot.isBlank()) {
                args.putString("status_snapshot", snapshot);
            }
            context.getContentResolver().call(PROVIDER_AUTHORITY, "register", null, args);
            if (!loggedBinderPublished) {
                Log.d("MonitorBinderHub: binder registered via provider, reason=" + reason);
                loggedBinderPublished = true;
            }
        } catch (IllegalArgumentException ignored) {
            // Provider not yet available, will retry on next trigger
        } catch (Throwable e) {
            Log.w("MonitorBinderHub publishToProvider failed", e);
        }
    }

    private static void scheduleRebroadcast() {
        Handlers.binder.postDelayed(() -> {
            if (bootCompleted) {
                ensureBinderRegistered("boot rebroadcast");
            }
        }, 5000L);
    }

}
