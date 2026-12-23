package io.github.adkimsm.cirno.utils;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Process;
import android.os.SystemClock;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.util.LruCache;

import com.topjohnwu.superuser.Shell;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.lang.reflect.Method;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import io.github.adkimsm.cirno.GlobalVars;
import io.github.adkimsm.cirno.binder.BinderService;
import io.github.adkimsm.cirno.configs.checkers.AppConfigs;
import io.github.adkimsm.cirno.configs.settings.GlobalSettings;
import io.github.adkimsm.cirno.entity.AppItem;
import io.github.adkimsm.cirno.log.Log;
import io.github.adkimsm.cirno.provide.ApplicationBinder;
import io.github.adkimsm.cirno.provide.BatteryOptimizationBinder;
import io.github.adkimsm.cirno.provide.BatteryOptimizationBinderFacade;
import io.github.adkimsm.cirno.provide.ApplicationBinderFacade;
import io.github.adkimsm.cirno.provide.FrozenStateBinder;
import io.github.adkimsm.cirno.provide.FrozenStateBinderFacade;
import io.github.adkimsm.cirno.ui.utils.PackageEventMonitor;
import io.github.adkimsm.cirno.ui.utils.RootPackageRepository;

public class PackageUtils {
    private static final LruCache<String, MonitorMetadata> monitorMetadata = new LruCache<>(256);
    private static final LruCache<String, Long> metadataRetryAfter = new LruCache<>(256);
    private static long metadataRevision = -1;

    private record MonitorMetadata(ApplicationInfo info, String label, Drawable icon) {
        boolean hasResources() {
            return label != null && icon != null;
        }
    }

    private static MonitorMetadata loadMonitorMetadata(PackageManager pm, String packageName, int userId) {
        String key = packageName + "#" + userId;
        MonitorMetadata cached = monitorMetadata.get(key);
        if (cached != null && cached.hasResources()) return cached;
        Long retryAfter = metadataRetryAfter.get(key);
        if (retryAfter != null && SystemClock.uptimeMillis() < retryAfter) return cached;

        ApplicationInfo info = cached == null ? null : cached.info();
        if (info == null) {
            if (userId != Process.myUserHandle().hashCode() && !PackageEventMonitor.INSTANCE.isMetadataAvailable()) {
                return null;
            }
            info = PackageEventMonitor.INSTANCE.loadApplicationInfo(pm, packageName, userId);
        }
        if (info == null) {
            metadataRetryAfter.put(key, SystemClock.uptimeMillis() + 10_000L);
            return null;
        }
        String label = cached == null ? null : cached.label();
        Drawable icon = cached == null ? null : cached.icon();
        try {
            if (label == null) label = info.loadLabel(pm).toString();
        } catch (RuntimeException ignored) {
        }
        try {
            if (icon == null) icon = info.loadIcon(pm);
        } catch (RuntimeException ignored) {
        }
        MonitorMetadata result = new MonitorMetadata(info, label, icon);
        monitorMetadata.put(key, result);
        if (result.hasResources()) {
            metadataRetryAfter.remove(key);
        } else {
            metadataRetryAfter.put(key, SystemClock.uptimeMillis() + 10_000L);
        }
        return result;
    }

    public static List<AppItem> filter(int type) {
        List<AppItem> list = new ArrayList<>();
        Context context = io.github.adkimsm.cirno.ui.utils.AppContext.INSTANCE.getContext();
        PackageManager pm = context.getPackageManager();
        LinkedHashSet<String> seen = new LinkedHashSet<>();
        LinkedHashSet<String> managedKeys = new LinkedHashSet<>(RootPackageRepository.INSTANCE.getManagedAppKeySet());
        if (managedKeys.isEmpty()) {
            List<Integer> userIds = getInstalledUserIdsByPm();
            for (int userId : userIds) {
                for (String pkg : getInstalledPackagesForUserByPm(userId)) {
                    managedKeys.add(pkg + "#" + userId);
                }
            }
        }

        for (String key : managedKeys) {
            int split = key.lastIndexOf('#');
            if (split <= 0 || split >= key.length() - 1) {
                continue;
            }
            String pkg = key.substring(0, split);
            int userId;
            try {
                userId = Integer.parseInt(key.substring(split + 1));
            } catch (NumberFormatException ignored) {
                continue;
            }
            if (pkg.isEmpty()) {
                continue;
            }
            ApplicationInfo info = getApplicationInfoAsUser(pm, pkg, userId);
            boolean system = PKGUtils.isSystemApp(info);
            if ((type == 1 && system) || (type == 2 && !system)) {
                continue;
            }
            String appKey = pkg + "#" + userId;
            if (!seen.add(appKey)) {
                continue;
            }

            AppItem item = new AppItem();
            item.packageName = pkg;
            item.userId = userId;
            try {
                item.appName = formatDisplayName(String.valueOf(info.loadLabel(pm)), userId);
                item.appIcon = info.loadIcon(pm);
            } catch (Throwable ignored) {
                item.appName = formatDisplayName(pkg, userId);
                item.appIcon = new ColorDrawable(0x00000000);
            }
            try {
                item.packageInfo = pm.getPackageInfo(pkg, PackageManager.GET_META_DATA);
            } catch (Throwable ignored) {
                item.packageInfo = new PackageInfo();
                item.packageInfo.packageName = pkg;
            }
                item.white = AppConfigs.isWhiteApp(pkg, item.userId);
                item.black = AppConfigs.isBlackApp(pkg, item.userId);
                item.backgroundPlay = AppConfigs.isBackgroundPlayAllowed(pkg, item.userId);
                item.locationCheck = AppConfigs.isLocationUseAllowed(pkg, item.userId) ? 1 : 0;
                item.networkCheck = AppConfigs.isNetworkMessageAllowed(pkg, item.userId);
                item.networkSpeedEnabled = AppConfigs.isNetworkSpeedAllowed(pkg, item.userId);
                item.blockAutostart = AppConfigs.isAutostartBlocked(pkg, item.userId);
                item.backgroundOomAdj = AppConfigs.getBackgroundOomAdj(pkg, item.userId);
            item.processConfig = !AppConfigs.getExcludedProcesses(pkg, item.userId).isEmpty()
                    || !AppConfigs.getKilledProcesses(pkg, item.userId).isEmpty();
            boolean takeoverEnabled = !system && GlobalVars.globalSettings != null
                    && GlobalSettings.BATTERY_OPT_MODE_APP.equals(GlobalVars.globalSettings.batteryOptimizationMode);
            BatteryOptimizationBinderFacade batteryBinder = takeoverEnabled ? BatteryOptimizationBinder.getInstance() : null;
            int batteryOptimizationState = batteryBinder == null
                    ? BatteryOptimizationBinderFacade.BATTERY_OPTIMIZATION_UNKNOWN
                    : batteryBinder.getBatteryOptimizationState(pkg, item.userId);
            item.idle = batteryOptimizationState
                    == BatteryOptimizationBinderFacade.BATTERY_OPTIMIZATION_DISABLED;
            list.add(item);
        }

        list.sort(
            Comparator
                .comparingInt(PackageUtils::getAppListPriority)
                .thenComparing(item -> item.appName == null ? "" : item.appName.toLowerCase(Locale.ROOT))
        );

        return list;
    }

    private static int getAppListPriority(AppItem item) {
        if (item.white) {
            return 0;
        }
        if (item.backgroundPlay || item.locationCheck != 0 || item.networkCheck
                || item.networkSpeedEnabled || item.processConfig || item.blockAutostart
                || AppConfigs.isValidBackgroundOomAdj(item.backgroundOomAdj)) {
            return 1;
        }
        if (item.black) {
            return 2;
        }
        return 3;
    }

    private static List<Integer> getInstalledUserIdsByPm() {
        LinkedHashSet<Integer> userIds = new LinkedHashSet<>();
        Pattern userPattern = Pattern.compile("UserInfo\\{(\\d+):");
        List<String> lines = runRootCommand("pm list users");
        if (lines.isEmpty()) {
            lines = runRootCommand("cmd user list");
        }
        for (String line : lines) {
            Matcher matcher = userPattern.matcher(line);
            if (matcher.find()) {
                userIds.add(Integer.parseInt(matcher.group(1)));
            }
        }
        if (userIds.isEmpty()) {
            userIds.add(0);
        }
        return new ArrayList<>(userIds);
    }

    private static List<String> getInstalledPackagesForUserByPm(int userId) {
        LinkedHashSet<String> packages = new LinkedHashSet<>();
        List<String> lines = runRootCommand("pm list packages --user " + userId);
        if (lines.isEmpty()) {
            lines = runRootCommand("cmd package list packages --user " + userId);
        }
        for (String line : lines) {
            if (line == null || line.isEmpty()) {
                continue;
            }
            if (line.startsWith("package:")) {
                String pkg = line.substring("package:".length()).trim();
                if (!pkg.isEmpty()) {
                    packages.add(pkg);
                }
            }
        }
        return new ArrayList<>(packages);
    }

    private static List<String> runRootCommand(String command) {
        try {
            Shell.Result result = Shell.cmd(command).exec();
            if (result != null && result.isSuccess()) {
                return result.getOut();
            }
        } catch (Throwable e) {
            Log.e("Root command failed: " + command, e);
        }
        return new ArrayList<>();
    }

    private static ApplicationInfo getApplicationInfoAsUser(PackageManager pm, String packageName, int userId) {
        try {
            Method method = pm.getClass().getMethod("getApplicationInfoAsUser", String.class, int.class, int.class);
            return (ApplicationInfo) method.invoke(pm, packageName, PackageManager.GET_META_DATA, userId);
        } catch (Throwable e) {
            Log.e("Failed to get application info as user " + userId, e);
        }

        try {
            return pm.getApplicationInfo(packageName, PackageManager.GET_META_DATA);
        } catch (Throwable e) {
            Log.w("Failed to get application info", e);
        }

        ApplicationInfo info = new ApplicationInfo();
        info.packageName = packageName;
        info.enabled = true;
        info.uid = Process.FIRST_APPLICATION_UID;
        return info;
    }

    public static List<AppItem> getFrozenApplication(Context context) {
        List<AppItem> result = new ArrayList<>();
        if (context == null) {
            return result;
        }

        PackageManager pm = context.getPackageManager();
        ApplicationBinderFacade applicationInterface = ApplicationBinder.getInstance();
        FrozenStateBinderFacade frozenStateInterface = FrozenStateBinder.getInstance();
        if (applicationInterface == null || frozenStateInterface == null) {
            applicationInterface = ApplicationBinder.getInstance();
            frozenStateInterface = FrozenStateBinder.getInstance();
        }
        if (applicationInterface == null || frozenStateInterface == null) {
            Log.d("Monitor data skipped: binder missing (Application=" + (applicationInterface != null) + ", FrozenState=" + (frozenStateInterface != null) + ")");
            return result;
        }

        LinkedHashSet<String> runningApps;
        List<String> frozenStates;

        BinderService.MonitorSnapshot monitorSnapshot = BinderService.getMonitorSnapshot();
        if (monitorSnapshot != null && monitorSnapshot.running != null && !monitorSnapshot.running.isEmpty()) {
            runningApps = new LinkedHashSet<>(monitorSnapshot.running);
            frozenStates = monitorSnapshot.frozenStates;
        } else {
            try {
                List<String> running = applicationInterface.getRunningApplication();
                if (running == null || running.isEmpty()) {
                    return result;
                }
                runningApps = new LinkedHashSet<>(running);
            } catch (Exception e) {
                Log.w("Monitor data failed: getRunningApplication", e);
                return result;
            }

            try {
                frozenStates = frozenStateInterface.getFrozenStates(new ArrayList<>(runningApps));
            } catch (Exception e) {
                Log.w("Monitor data failed: getFrozenStates", e);
                frozenStates = null;
            }
        }

        // getFrozenApplication is called by the single MonitorViewModel loader.
        long revision = PackageEventMonitor.INSTANCE.getRevision().getValue();
        if (revision != metadataRevision) {
            monitorMetadata.evictAll();
            metadataRetryAfter.evictAll();
            metadataRevision = revision;
        }

        int index = 0;
        for (String entry : runningApps) {
            RunningApp runningApp = parseRunningApp(entry);
            if (runningApp == null) {
                index++;
                continue;
            }

            MonitorMetadata metadata = loadMonitorMetadata(pm, runningApp.packageName, runningApp.userId);

            String frozenData;
            try {
                if (frozenStates != null && index < frozenStates.size()) {
                    frozenData = frozenStates.get(index);
                } else {
                    frozenData = frozenStateInterface.isFrozen(runningApp.packageName, runningApp.userId);
                }
            } catch (Exception e) {
                index++;
                continue;
            }
            FrozenSnapshot snapshot = parseFrozenSnapshot(frozenData);

            AppItem item = new AppItem();
            item.packageName = runningApp.packageName;
            item.userId = runningApp.userId;
            item.appName = formatDisplayName(metadata == null || metadata.label() == null
                    ? runningApp.packageName : metadata.label(), runningApp.userId);
            item.appIcon = metadata == null || metadata.icon() == null
                    ? new ColorDrawable(0x00000000) : metadata.icon();
            if (metadata != null) {
                item.applicationInfo = metadata.info();
                item.systemApp = PKGUtils.isSystemApp(metadata.info());
            }
            item.applicationProcessCount = snapshot.processCount;
            item.frozenProcessCount = snapshot.frozenCount;
            item.isFrozen = snapshot.isFrozen;
            item.frozenType = item.isFrozen ? "V2" : null;
            item.rss = snapshot.rss;
            item.cpuUsage = snapshot.cpuUsage;
            item.notFrozenReason = item.isFrozen ? null : snapshot.reason;
            item.processConfig = !AppConfigs.getExcludedProcesses(runningApp.packageName, runningApp.userId).isEmpty()
                    || !AppConfigs.getKilledProcesses(runningApp.packageName, runningApp.userId).isEmpty();
            item.networkSpeedEnabled = AppConfigs.isNetworkSpeedAllowed(runningApp.packageName, runningApp.userId);
            result.add(item);
            index++;
        }

        result.sort(
            Comparator
                .comparing((AppItem item) -> !item.isFrozen)
                        .thenComparing(item -> item.systemApp)
                .thenComparing(item -> item.appName == null ? "" : item.appName.toLowerCase(Locale.ROOT))
        );

        return result;
    }

    private static String formatDisplayName(String appName, int userId) {
        String base = appName == null ? "" : appName;
        if (userId == 0) {
            return base;
        }
        return base + "#" + userId;
    }

    private static long readProcessRssKb(int pid) {
        if (pid <= 0) {
            return 0L;
        }

        Long direct = readRssFromStatusFile("/proc/" + pid + "/status");
        if (direct != null) {
            return direct;
        }

        List<String> out = runRootCommand("cat /proc/" + pid + "/status");
        for (String line : out) {
            if (line == null) {
                continue;
            }
            String trimmed = line.trim();
            if (!trimmed.startsWith("VmRSS:")) {
                continue;
            }
            String[] parts = trimmed.split("\\s+");
            if (parts.length >= 2) {
                try {
                    return Long.parseLong(parts[1]);
                } catch (NumberFormatException ignored) {
                }
            }
        }
        return 0L;
    }

    private static Long readRssFromStatusFile(String path) {
        File file = new File(path);
        if (!file.exists() || !file.canRead()) {
            return null;
        }
        try (BufferedReader reader = new BufferedReader(new FileReader(file))) {
            String line;
            while ((line = reader.readLine()) != null) {
                String trimmed = line.trim();
                if (!trimmed.startsWith("VmRSS:")) {
                    continue;
                }
                String[] parts = trimmed.split("\\s+");
                if (parts.length >= 2) {
                    return Long.parseLong(parts[1]);
                }
            }
        } catch (IOException | NumberFormatException ignored) {
        }
        return null;
    }

    private static RunningApp parseRunningApp(String value) {
        if (value == null || value.isEmpty()) {
            return null;
        }
        String[] split = value.split(":");
        if (split.length < 2) {
            return null;
        }
        try {
            return new RunningApp(split[0], Integer.parseInt(split[1]));
        } catch (NumberFormatException ignored) {
        }
        return null;
    }

    private static FrozenSnapshot parseFrozenSnapshot(String value) {
        FrozenSnapshot snapshot = new FrozenSnapshot();
        if (value == null || value.isEmpty()) {
            return snapshot;
        }
        snapshot.rss = parseIntBetween(value, "RSS[", "]", 0);
        snapshot.cpuUsage = parseFloatBetween(value, "CPU[", "]", 0f);
        if (value.startsWith("V2(")) {
            int slash = value.indexOf('/');
            int close = value.indexOf(')');
            if (slash > 3 && close > slash) {
                snapshot.frozenCount = parseIntSafe(value.substring(3, slash), 0);
                snapshot.processCount = parseIntSafe(value.substring(slash + 1, close), 0);
            }
            snapshot.isFrozen = snapshot.frozenCount > 0;
            return snapshot;
        }

        snapshot.isFrozen = false;
        snapshot.reason = parseStringBetween(value, "NOT_FROZEN[", "]", "UNKNOWN");
        snapshot.processCount = parseIntBetween(value, "PROCESS_COUNT[", "]", 0);
        snapshot.frozenCount = parseIntBetween(value, "FROZEN_COUNT[", "]", 0);
        return snapshot;
    }

    private static String parseStringBetween(String source, String start, String end, String fallback) {
        int i = source.indexOf(start);
        if (i < 0) {
            return fallback;
        }
        int j = source.indexOf(end, i + start.length());
        if (j < 0) {
            return fallback;
        }
        return source.substring(i + start.length(), j);
    }

    private static int parseIntBetween(String source, String start, String end, int fallback) {
        String v = parseStringBetween(source, start, end, null);
        if (v == null) {
            return fallback;
        }
        return parseIntSafe(v, fallback);
    }

    private static int parseIntSafe(String value, int fallback) {
        try {
            return Integer.parseInt(value.trim());
        } catch (NumberFormatException ignored) {
        }
        return fallback;
    }

    private static float parseFloatBetween(String source, String start, String end, float fallback) {
        String v = parseStringBetween(source, start, end, null);
        if (v == null) {
            return fallback;
        }
        try {
            return Float.parseFloat(v.trim());
        } catch (NumberFormatException ignored) {
        }
        return fallback;
    }

    private static final class RunningApp {
        private final String packageName;
        private final int userId;

        private RunningApp(String packageName, int userId) {
            this.packageName = packageName;
            this.userId = userId;
        }
    }

    private static final class FrozenSnapshot {
        private boolean isFrozen;
        private String reason = "UNKNOWN";
        private int processCount;
        private int frozenCount;
        private long rss;
        private float cpuUsage;
    }
}
