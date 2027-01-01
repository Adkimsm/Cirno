package io.github.adkimsm.cirno.configs;

import android.os.FileObserver;
import android.os.Handler;
import android.os.SystemClock;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import io.github.adkimsm.cirno.GlobalVars;
import io.github.adkimsm.cirno.configs.checkers.AppConfigs;
import io.github.adkimsm.cirno.configs.policy.PolicyKey;
import io.github.adkimsm.cirno.configs.settings.ApplicationSettings;
import io.github.adkimsm.cirno.configs.settings.GlobalSettings;
import io.github.adkimsm.cirno.entity.AppRecord;
import io.github.adkimsm.cirno.handlers.NotificationExemptionHandler;
import io.github.adkimsm.cirno.log.Log;
import io.github.adkimsm.cirno.rekernel.ReKernel;
import io.github.adkimsm.cirno.services.AppService;
import io.github.adkimsm.cirno.services.AudioPlaybackEvidence;
import io.github.adkimsm.cirno.services.BatteryOptimizationService;
import io.github.adkimsm.cirno.services.FreezerService;
import io.github.adkimsm.cirno.services.LocationEvidence;
import io.github.adkimsm.cirno.services.NetworkSpeedMonitor;
import io.github.adkimsm.cirno.services.OomAdjService;
import io.github.adkimsm.cirno.services.RecordingEvidence;
import io.github.adkimsm.cirno.threads.FreezerHandler;
import io.github.adkimsm.cirno.threads.Handlers;
import io.github.adkimsm.cirno.utils.FrozenRW;

public class ConfigFileObserver extends FileObserver {
    private static final String GLOBAL_SETTINGS_FILE = "GlobalSettings.json";
    private static final String APPLICATION_SETTINGS_FILE = "ApplicationSettings.json";
    private static final int SELF_EVENTS = FileObserver.DELETE_SELF | FileObserver.MOVE_SELF;
    // 监听 CLOSE_WRITE 而非 MODIFY，避免单次写盘因分块写入触发多条中途事件
    private static final int FILE_EVENTS = FileObserver.CLOSE_WRITE | FileObserver.MOVED_TO | FileObserver.DELETE;
    private static final int WATCH_MASK = SELF_EVENTS | FILE_EVENTS;
    private static final long FILE_RELOAD_DEBOUNCE_MS = 300L;
    private static final long DIR_REBUILD_DEBOUNCE_MS = 1000L;
    private static final int MAX_READ_RETRIES = 3;

    private static final Object READ_LOCK = new Object();
    private static final Object SCHEDULE_LOCK = new Object();
    private static final Object RELOAD_TOKEN = new Object();
    private static long eventGeneration;
    private static boolean pendingRewatch;

    private static final Object PENDING_FREEZER_LOCK = new Object();
    private static final Object FREEZER_RECONCILE_TOKEN = new Object();
    private static final PendingFreezerBatch PENDING_FREEZER_BATCH = new PendingFreezerBatch();

    public ConfigFileObserver() {
        super(new File(GlobalVars.CONFIG_DIR), WATCH_MASK);
        reInit();
        readConfigSynchronized(false);
    }

    @Override
    public void onEvent(int event, String path) {
        int masked = event & FileObserver.ALL_EVENTS;
        if ((masked & SELF_EVENTS) != 0) {
            Log.w("配置监听：配置目录被删除/移动 EVENT " + masked);
            scheduleReload(DIR_REBUILD_DEBOUNCE_MS, true);
            return;
        }
        if ((masked & FILE_EVENTS) != 0) {
            if (!GLOBAL_SETTINGS_FILE.equals(path) && !APPLICATION_SETTINGS_FILE.equals(path)) {
                return;
            }
            scheduleReload(FILE_RELOAD_DEBOUNCE_MS, false);
        }
    }

    private void scheduleReload(long delayMs, boolean rewatch) {
        Handler handler = Handlers.config;
        synchronized (SCHEDULE_LOCK) {
            final long generation = ++eventGeneration;
            if (rewatch) {
                pendingRewatch = true;
            }
            // 仅取消本模块的 RELOAD_TOKEN，保证队列里永远最多 1 个任务且始终保留最后一次事件，
            // 同时不误清同线程上 BatteryOptimizationService 的同步任务
            handler.removeCallbacksAndMessages(RELOAD_TOKEN);
            handler.postAtTime(
                    () -> executeScheduledReload(generation, 0),
                    RELOAD_TOKEN,
                    SystemClock.uptimeMillis() + delayMs);
        }
    }

    private void executeScheduledReload(long expectedGeneration, int retryCount) {
        boolean doRewatch;
        synchronized (SCHEDULE_LOCK) {
            if (expectedGeneration != eventGeneration) {
                return;
            }
            doRewatch = pendingRewatch;
            pendingRewatch = false;
        }
        if (doRewatch) {
            reInit();
            // 目录被删除后内核会移除 inotify watch，必须重新注册
            startWatching();
        }
        ConfigManagerJson.ReadResult result = readConfigSynchronized(true);
        if ((result == ConfigManagerJson.ReadResult.READ_FAILED
                || result == ConfigManagerJson.ReadResult.INVALID_JSON)
                && retryCount < MAX_READ_RETRIES) {
            Handler handler = Handlers.config;
            synchronized (SCHEDULE_LOCK) {
                // 若期间已有更新的文件事件到达，不再用旧重试覆盖最新任务
                if (expectedGeneration != eventGeneration) {
                    return;
                }
                handler.removeCallbacksAndMessages(RELOAD_TOKEN);
                handler.postAtTime(
                        () -> executeScheduledReload(expectedGeneration, retryCount + 1),
                        RELOAD_TOKEN,
                        SystemClock.uptimeMillis() + FILE_RELOAD_DEBOUNCE_MS);
            }
        }
    }

    public static void cancelPendingReload() {
        synchronized (SCHEDULE_LOCK) {
            eventGeneration++;
            pendingRewatch = false;
            Handlers.config.removeCallbacksAndMessages(RELOAD_TOKEN);
        }
        synchronized (PENDING_FREEZER_LOCK) {
            PENDING_FREEZER_BATCH.clear();
            FreezerHandler.handler.removeCallbacksAndMessages(FREEZER_RECONCILE_TOKEN);
        }
    }

    private static ConfigManagerJson.ReadResult readConfigSynchronized(boolean logHotReload) {
        synchronized (READ_LOCK) {
            GlobalSettings oldGlobal = GlobalVars.globalSettings;
            ApplicationSettings oldApps = GlobalVars.applicationSettings;

            ConfigManagerJson.ReadResult result = ConfigManager.manager.readConfig();
            if (result == ConfigManagerJson.ReadResult.READ_FAILED
                    || result == ConfigManagerJson.ReadResult.INVALID_JSON) {
                // 双文件读取部分失败时回滚到旧快照，确保后续重试仍能计算完整 Diff
                if (oldGlobal != null) {
                    GlobalVars.globalSettings = oldGlobal;
                }
                if (oldApps != null) {
                    GlobalVars.applicationSettings = oldApps;
                }
                return result;
            }

            GlobalSettings newGlobal = GlobalVars.globalSettings;
            ApplicationSettings newApps = GlobalVars.applicationSettings;
            ConfigChangeSet changeSet = diff(oldGlobal, newGlobal, oldApps, newApps);

            if (logHotReload) {
                Log.d("配置热更新：已重载配置 (hasChanges=" + changeSet.hasAnySubsystemChange() + ")");
            }

            if (!changeSet.hasAnySubsystemChange()) {
                return result;
            }

            if (changeSet.freezerModeChanged || changeSet.freezerReconcileNeeded || changeSet.vendorNetSyncNeeded) {
                enqueueFreezerReconcile(
                        oldGlobal != null ? oldGlobal.freezerMode : null,
                        newGlobal != null ? newGlobal.freezerMode : null,
                        oldApps,
                        newApps,
                        changeSet.freezerReconcileNeeded,
                        changeSet.vendorNetSyncNeeded);
            }

            if (!changeSet.changedOomAdjKeys.isEmpty()) {
                applyChangedOomAdj(changeSet.changedOomAdjKeys);
            }
            if (changeSet.batteryOptimizationNeeded) {
                BatteryOptimizationService.requestSync(0);
            }
            if (changeSet.networkSpeedMonitorNeeded) {
                NetworkSpeedMonitor.onConfigurationChanged();
            }
            if (changeSet.rekernelSyncNeeded) {
                ReKernel.syncMonitorNetApps();
            }
            if (changeSet.notificationRefreshNeeded) {
                NotificationExemptionHandler.requestRefresh();
            }
            if (changeSet.audioEvidenceNeeded) {
                List<AppRecord> allRecords = AppService.getAllRecordsSnapshot();
                List<AppRecord> newlyAllowed = selectRecordsByKeys(allRecords, changeSet.newlyAllowedAudioKeys);
                AudioPlaybackEvidence.onConfigurationChanged(allRecords, newlyAllowed);
            }
            if (changeSet.locationEvidenceNeeded) {
                LocationEvidence.onConfigurationChanged();
            }
            if (changeSet.recordingEvidenceNeeded) {
                RecordingEvidence.onConfigurationChanged();
            }
            return result;
        }
    }

    private static void enqueueFreezerReconcile(
            String oldMode,
            String newMode,
            ApplicationSettings oldApps,
            ApplicationSettings newApps,
            boolean reconcile,
            boolean vendorNetSync) {
        synchronized (PENDING_FREEZER_LOCK) {
            PENDING_FREEZER_BATCH.merge(oldMode, newMode, oldApps, newApps, reconcile, vendorNetSync);
            FreezerHandler.handler.removeCallbacksAndMessages(FREEZER_RECONCILE_TOKEN);
            FreezerHandler.handler.postAtTime(
                    ConfigFileObserver::runPendingFreezerReconcile,
                    FREEZER_RECONCILE_TOKEN,
                    SystemClock.uptimeMillis());
        }
    }

    private static void runPendingFreezerReconcile() {
        final FreezerReconcileSnapshot snapshot;
        synchronized (PENDING_FREEZER_LOCK) {
            snapshot = PENDING_FREEZER_BATCH.take();
        }
        if (snapshot == null) {
            return;
        }

        boolean modeChanged = snapshot.oldMode != null
                && snapshot.newMode != null
                && !snapshot.oldMode.equals(snapshot.newMode);
        if (modeChanged
                && GlobalVars.globalSettings != null
                && snapshot.newMode.equals(GlobalVars.globalSettings.freezerMode)) {
            if (GlobalSettings.FREEZER_MODE_FROZEN.equals(snapshot.newMode)) {
                FrozenRW.ensureFrozenCgroups();
            }
            List<AppRecord> frozenRecords = FreezerService.getFrozenRecordsSnapshot();
            // 各进程已记录自身被冻结的模式与路径，先按原记录解冻（Frozen 模式会优先迁回原 cgroup），
            // 再按新模式重冻，不再临时篡改 globalSettings.freezerMode。
            String switchReason = "切换冻结模式(" + snapshot.oldMode + "->" + snapshot.newMode + ")";
            FreezerService.thawRecords(frozenRecords, switchReason);
            FreezerService.freezeRecords(frozenRecords, switchReason);
        }

        if (snapshot.reconcile) {
            FreezerService.reconcileAfterConfigChange(snapshot.oldApps, snapshot.newApps);
        }
        if (snapshot.vendorNetSync || modeChanged || snapshot.reconcile) {
            FreezerService.syncVendorNetworkMonitor();
        }
    }

    static final class FreezerReconcileSnapshot {
        final String oldMode;
        final String newMode;
        final ApplicationSettings oldApps;
        final ApplicationSettings newApps;
        final boolean reconcile;
        final boolean vendorNetSync;

        FreezerReconcileSnapshot(
                String oldMode,
                String newMode,
                ApplicationSettings oldApps,
                ApplicationSettings newApps,
                boolean reconcile,
                boolean vendorNetSync) {
            this.oldMode = oldMode;
            this.newMode = newMode;
            this.oldApps = oldApps;
            this.newApps = newApps;
            this.reconcile = reconcile;
            this.vendorNetSync = vendorNetSync;
        }
    }

    static final class PendingFreezerBatch {
        private boolean scheduled;
        private String oldMode;
        private String newMode;
        private ApplicationSettings oldApps;
        private ApplicationSettings newApps;
        private boolean reconcile;
        private boolean vendorNetSync;

        void merge(
                String oldMode,
                String newMode,
                ApplicationSettings oldApps,
                ApplicationSettings newApps,
                boolean reconcile,
                boolean vendorNetSync) {
            if (!scheduled) {
                this.oldMode = oldMode;
                this.oldApps = oldApps;
                this.scheduled = true;
            }
            this.newMode = newMode;
            this.newApps = newApps;
            this.reconcile |= reconcile;
            this.vendorNetSync |= vendorNetSync;
        }

        FreezerReconcileSnapshot take() {
            if (!scheduled) {
                return null;
            }
            FreezerReconcileSnapshot snapshot = new FreezerReconcileSnapshot(
                    oldMode, newMode, oldApps, newApps, reconcile, vendorNetSync);
            clear();
            return snapshot;
        }

        void clear() {
            scheduled = false;
            oldMode = null;
            newMode = null;
            oldApps = null;
            newApps = null;
            reconcile = false;
            vendorNetSync = false;
        }
    }

    private static void applyChangedOomAdj(Set<String> changedKeys) {
        for (AppRecord record : AppService.getAllRecordsSnapshot()) {
            if (record == null || record.getProcessRecords().isEmpty()) {
                continue;
            }
            if (record.getAppState().isVisible()) {
                continue;
            }
            if (changedKeys.contains(PolicyKey.of(record.getPackageName(), record.getUserId()))) {
                OomAdjService.applyForAppAsync(record);
            }
        }
    }

    private static List<AppRecord> selectRecordsByKeys(List<AppRecord> records, Set<String> keys) {
        if (records == null || records.isEmpty() || keys == null || keys.isEmpty()) {
            return Collections.emptyList();
        }
        List<AppRecord> matched = new ArrayList<>();
        for (AppRecord record : records) {
            if (record == null || record.getProcessRecords().isEmpty()) {
                continue;
            }
            if (keys.contains(PolicyKey.of(record.getPackageName(), record.getUserId()))) {
                matched.add(record);
            }
        }
        return matched;
    }

    static ConfigChangeSet diff(
            GlobalSettings oldGlobal,
            GlobalSettings newGlobal,
            ApplicationSettings oldApps,
            ApplicationSettings newApps) {
        if (oldGlobal == null || oldApps == null) {
            Set<String> initialOomKeys = collectChangedOomAdjKeys(null, newApps);
            return new ConfigChangeSet(
                    false,
                    true,
                    true,
                    true,
                    true,
                    true,
                    true,
                    true,
                    true,
                    true,
                    initialOomKeys,
                    Collections.emptySet());
        }

        boolean freezerModeChanged = !Objects.equals(
                oldGlobal.freezerMode,
                newGlobal != null ? newGlobal.freezerMode : null);
        boolean whiteChanged = !setsEqual(oldApps.whiteApps, newApps != null ? newApps.whiteApps : null);
        boolean blackChanged = !setsEqual(oldApps.blackApps, newApps != null ? newApps.blackApps : null);
        boolean audioAppsChanged = !setsEqual(
                oldApps.backgroundPlayApps,
                newApps != null ? newApps.backgroundPlayApps : null);
        boolean locationAppsChanged = !setsEqual(
                oldApps.locationUseApps,
                newApps != null ? newApps.locationUseApps : null);
        boolean networkMessageChanged = !setsEqual(
                oldApps.networkMessageApps,
                newApps != null ? newApps.networkMessageApps : null);
        boolean networkSpeedChanged = !setsEqual(
                oldApps.networkSpeedApps,
                newApps != null ? newApps.networkSpeedApps : null);
        boolean ongoingNotificationChanged = !setsEqual(
                oldApps.ongoingNotificationApps,
                newApps != null ? newApps.ongoingNotificationApps : null);
        boolean processPolicyChanged = !setsEqual(
                oldApps.frozenProcessExclusions,
                newApps != null ? newApps.frozenProcessExclusions : null)
                || !setsEqual(
                oldApps.killedProcesses,
                newApps != null ? newApps.killedProcesses : null);

        boolean freezerReconcileNeeded = whiteChanged
                || blackChanged
                || audioAppsChanged
                || locationAppsChanged
                || networkSpeedChanged
                || ongoingNotificationChanged
                || processPolicyChanged;
        boolean vendorNetSyncNeeded = networkMessageChanged || freezerModeChanged || freezerReconcileNeeded;
        boolean batteryOptimizationNeeded = !Objects.equals(
                oldGlobal.batteryOptimizationMode,
                newGlobal != null ? newGlobal.batteryOptimizationMode : null)
                || !mapsEqual(
                oldApps.batteryOptimizationApps,
                newApps != null ? newApps.batteryOptimizationApps : null);
        boolean audioEvidenceNeeded = audioAppsChanged || blackChanged;
        Set<String> changedOomAdjKeys = collectChangedOomAdjKeys(oldApps, newApps);
        Set<String> newlyAllowedAudioKeys = audioEvidenceNeeded
                ? collectNewlyAllowedAudioKeys(oldApps, newApps)
                : Collections.emptySet();

        return new ConfigChangeSet(
                freezerModeChanged,
                freezerReconcileNeeded,
                vendorNetSyncNeeded,
                networkMessageChanged,
                batteryOptimizationNeeded,
                networkSpeedChanged,
                ongoingNotificationChanged || blackChanged,
                audioEvidenceNeeded,
                locationAppsChanged || blackChanged,
                blackChanged,
                changedOomAdjKeys,
                newlyAllowedAudioKeys);
    }

    static Set<String> collectChangedOomAdjKeys(ApplicationSettings oldApps, ApplicationSettings newApps) {
        if (newApps == null || newApps.backgroundOomAdjApps == null || newApps.backgroundOomAdjApps.isEmpty()) {
            return Collections.emptySet();
        }
        Map<String, Integer> oldMap = oldApps != null ? oldApps.backgroundOomAdjApps : null;
        Set<String> changed = new HashSet<>();
        for (Map.Entry<String, Integer> entry : newApps.backgroundOomAdjApps.entrySet()) {
            String key = entry.getKey();
            Integer value = entry.getValue();
            if (key == null || value == null || !AppConfigs.isValidBackgroundOomAdj(value)) {
                continue;
            }
            Integer oldValue = oldMap != null ? oldMap.get(key) : null;
            if (!Objects.equals(oldValue, value)) {
                changed.add(key);
            }
        }
        return changed;
    }

    static Set<String> collectNewlyAllowedAudioKeys(ApplicationSettings oldApps, ApplicationSettings newApps) {
        if (newApps == null || newApps.backgroundPlayApps == null || newApps.backgroundPlayApps.isEmpty()) {
            return Collections.emptySet();
        }
        Set<String> newlyAllowed = new HashSet<>();
        for (String key : newApps.backgroundPlayApps) {
            if (key == null || key.isEmpty()) {
                continue;
            }
            if (newApps.blackApps != null && newApps.blackApps.contains(key)) {
                continue;
            }
            boolean wasAllowed = oldApps != null
                    && oldApps.backgroundPlayApps != null
                    && oldApps.backgroundPlayApps.contains(key)
                    && (oldApps.blackApps == null || !oldApps.blackApps.contains(key));
            if (!wasAllowed) {
                newlyAllowed.add(key);
            }
        }
        return newlyAllowed;
    }

    private static boolean setsEqual(Set<String> first, Set<String> second) {
        Set<String> left = first == null ? Collections.emptySet() : first;
        Set<String> right = second == null ? Collections.emptySet() : second;
        return left.equals(right);
    }

    private static <K, V> boolean mapsEqual(Map<K, V> first, Map<K, V> second) {
        Map<K, V> left = first == null ? Collections.emptyMap() : first;
        Map<K, V> right = second == null ? Collections.emptyMap() : second;
        return left.equals(right);
    }

    static final class ConfigChangeSet {
        final boolean freezerModeChanged;
        final boolean freezerReconcileNeeded;
        final boolean vendorNetSyncNeeded;
        final boolean rekernelSyncNeeded;
        final boolean batteryOptimizationNeeded;
        final boolean networkSpeedMonitorNeeded;
        final boolean notificationRefreshNeeded;
        final boolean audioEvidenceNeeded;
        final boolean locationEvidenceNeeded;
        final boolean recordingEvidenceNeeded;
        final Set<String> changedOomAdjKeys;
        final Set<String> newlyAllowedAudioKeys;

        ConfigChangeSet(
                boolean freezerModeChanged,
                boolean freezerReconcileNeeded,
                boolean vendorNetSyncNeeded,
                boolean rekernelSyncNeeded,
                boolean batteryOptimizationNeeded,
                boolean networkSpeedMonitorNeeded,
                boolean notificationRefreshNeeded,
                boolean audioEvidenceNeeded,
                boolean locationEvidenceNeeded,
                boolean recordingEvidenceNeeded,
                Set<String> changedOomAdjKeys,
                Set<String> newlyAllowedAudioKeys) {
            this.freezerModeChanged = freezerModeChanged;
            this.freezerReconcileNeeded = freezerReconcileNeeded;
            this.vendorNetSyncNeeded = vendorNetSyncNeeded;
            this.rekernelSyncNeeded = rekernelSyncNeeded;
            this.batteryOptimizationNeeded = batteryOptimizationNeeded;
            this.networkSpeedMonitorNeeded = networkSpeedMonitorNeeded;
            this.notificationRefreshNeeded = notificationRefreshNeeded;
            this.audioEvidenceNeeded = audioEvidenceNeeded;
            this.locationEvidenceNeeded = locationEvidenceNeeded;
            this.recordingEvidenceNeeded = recordingEvidenceNeeded;
            this.changedOomAdjKeys = changedOomAdjKeys;
            this.newlyAllowedAudioKeys = newlyAllowedAudioKeys;
        }

        boolean hasAnySubsystemChange() {
            return freezerModeChanged
                    || freezerReconcileNeeded
                    || vendorNetSyncNeeded
                    || rekernelSyncNeeded
                    || batteryOptimizationNeeded
                    || networkSpeedMonitorNeeded
                    || notificationRefreshNeeded
                    || audioEvidenceNeeded
                    || locationEvidenceNeeded
                    || recordingEvidenceNeeded
                    || !changedOomAdjKeys.isEmpty();
        }
    }

    public void reInit() {
        File configDir = new File(GlobalVars.CONFIG_DIR);
        if (!configDir.exists())
            configDir.mkdir();
        File logDir = new File(GlobalVars.LOG_DIR);
        if (!logDir.exists())
            logDir.mkdir();
    }
}
