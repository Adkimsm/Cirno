package io.github.adkimsm.cirno.utils;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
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

import io.github.adkimsm.cirno.binder.BinderService;
import io.github.adkimsm.cirno.configs.checkers.AppConfigs;
import io.github.adkimsm.cirno.entity.AppItem;
import io.github.adkimsm.cirno.log.Log;
import io.github.adkimsm.cirno.provide.ApplicationBinder;
import io.github.adkimsm.cirno.provide.ApplicationBinderFacade;
import io.github.adkimsm.cirno.provide.FrozenStateBinder;
import io.github.adkimsm.cirno.provide.FrozenStateBinderFacade;
import io.github.adkimsm.cirno.ui.utils.PackageEventMonitor;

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
            try {
                info = BinderService.getApplicationInfo(packageName, userId);
            } catch (IllegalStateException e) {
                metadataRetryAfter.put(key, SystemClock.uptimeMillis() + 10_000L);
                return cached;
            }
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
