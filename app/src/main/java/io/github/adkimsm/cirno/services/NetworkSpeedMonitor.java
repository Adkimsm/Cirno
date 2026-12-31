package io.github.adkimsm.cirno.services;

import android.os.IBinder;
import android.os.SystemClock;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import io.github.adkimsm.cirno.GlobalVars;
import io.github.adkimsm.cirno.configs.checkers.AppConfigs;
import io.github.adkimsm.cirno.entity.AppRecord;
import io.github.adkimsm.cirno.entity.AppState;
import io.github.adkimsm.cirno.log.Diagnostics;
import io.github.adkimsm.cirno.log.Log;
import io.github.adkimsm.cirno.reflect.CakeReflection;
import io.github.adkimsm.cirno.threads.FreezerHandler;
import io.github.adkimsm.cirno.threads.Handlers;
import io.github.adkimsm.cirno.virtuals.ProcessRecord;

public final class NetworkSpeedMonitor {
    private static volatile NetworkSpeedMonitor current;
    // Only speed results cross threads. Membership and sampling belong to Handlers.network.
    private final Map<Integer, long[]> speeds = new ConcurrentHashMap<>();
    private final Map<Integer, Sample> samples = new HashMap<>();
    private IBinder netStats;
    private Method readMethod;
    private Method statsSizeMethod;
    private Method statsGetValuesMethod;
    private Field entryRxBytesField;
    private Field entryTxBytesField;

    public static synchronized void init() {
        if (current == null) current = new NetworkSpeedMonitor();
        onConfigurationChanged();
    }

    public static void onConfigurationChanged() {
        NetworkSpeedMonitor monitor = current;
        if (monitor == null) return;
        Handlers.network.post(() -> {
            if (current != monitor) return;
            // Reconcile once on startup/config reload, never on a sampling tick.
            for (AppRecord record : AppService.getAllRecordsSnapshot()) {
                monitor.update(record);
            }
        });
    }

    public static void onProcessesChanged(AppRecord record) {
        NetworkSpeedMonitor monitor = current;
        if (monitor == null || record == null || !AppConfigs.hasAnyNetworkSpeedApps()
                || !AppConfigs.isNetworkSpeedAllowed(record.getPackageName(), record.getUserId())) return;
        Handlers.network.post(() -> {
            if (current == monitor) monitor.update(record);
        });
    }

    public static synchronized void stopForHotReload() {
        NetworkSpeedMonitor previous = current;
        current = null;
        if (previous != null) Handlers.network.removeCallbacksAndMessages(previous);
    }

    private static boolean eligible(AppRecord record, AppState state) {
        if (record.getAppState() != state || AppService.peek(record.getPackageName(), record.getUserId()) != record
                || !AppConfigs.isNetworkSpeedAllowed(record.getPackageName(), record.getUserId())) return false;
        // A partially frozen package may still have a running process.
        try {
            for (ProcessRecord process : record.getProcessRecords()) {
                if (!process.isFrozen() && !process.isDeathProcess()) return true;
            }
        } catch (Throwable error) {
            Diagnostics.warn("网速监控无法读取进程状态", error);
        }
        return false;
    }

    private void update(AppRecord record) {
        int uid = record.getUid();
        AppState state = record.getAppState();
        Sample sample = samples.get(uid);
        boolean enabled = eligible(record, state);
        if (sample != null && (!enabled || sample.owners.get(record) != state)
                && sample.owners.remove(record) != null && sample.owners.isEmpty()) {
            sample.stop();
            sample = null;
        }
        if (!enabled) {
            if (state.isNetworkActive()) publish(record, state, false);
            return;
        }
        if (sample == null) {
            sample = new Sample(uid);
            samples.put(uid, sample);
            sample.owners.put(record, state);
            sample.run(); // Establish a baseline before the first freeze deadline.
        } else {
            sample.owners.put(record, state);
        }
    }

    private void publish(AppRecord record, AppState state, boolean active) {
        synchronized (state) {
            if (current != this || record.getAppState() != state) return;
            if (state.setNetworkActive(active) && !active && !record.isFrozen()
                    && !record.getProcessRecords().isEmpty()) FreezerHandler.sendFreezeMessage(record, "网速恢复空闲");
        }
    }

    private final class Sample implements Runnable {
        final int uid;
        final Map<AppRecord, AppState> owners = new IdentityHashMap<>();
        final Rate rate = new Rate();

        Sample(int uid) { this.uid = uid; }

        void stop() {
            Handlers.network.removeCallbacks(this);
            samples.remove(uid);
            speeds.remove(uid);
        }

        @Override public void run() {
            if (current != NetworkSpeedMonitor.this || samples.get(uid) != this) return;
            owners.entrySet().removeIf(entry -> {
                if (eligible(entry.getKey(), entry.getValue())) return false;
                publish(entry.getKey(), entry.getValue(), false);
                return true;
            });
            if (owners.isEmpty()) {
                stop();
                return;
            }
            long delay = 1000;
            try {
                long[] totals = readTotals(uid);
                long[] speed = rate.update(totals[0], totals[1], SystemClock.elapsedRealtime());
                if (speed != null) {
                    speeds.put(uid, speed);
                    int threshold = GlobalVars.globalSettings != null ? GlobalVars.globalSettings.networkSpeedThreshold : 102400;
                    boolean active = speed[0] + speed[1] > threshold;
                    owners.forEach((record, state) -> publish(record, state, active));
                }
            } catch (Throwable error) {
                delay = rate.failed();
                speeds.remove(uid);
                if (rate.failures == 1) Log.w("NetworkSpeedMonitor: 读取失败 uid=" + uid, error);
                // Tolerate a transient failure, but don't retain an exemption throughout backoff.
                if (rate.failures >= 2) owners.forEach((record, state) -> publish(record, state, false));
            }
            if (current == NetworkSpeedMonitor.this) Handlers.network.postDelayed(this, NetworkSpeedMonitor.this, delay);
        }
    }

    static final class Rate {
        private long rx, tx, time = -1;
        private int failures;

        long[] update(long received, long sent, long now) {
            long elapsed = now - time;
            long[] speed = time < 0 || elapsed <= 0 ? null : new long[]{
                    Math.max(0, received - rx) * 1000 / elapsed,
                    Math.max(0, sent - tx) * 1000 / elapsed};
            rx = received;
            tx = sent;
            time = now;
            failures = 0;
            return speed;
        }

        long failed() {
            failures = Math.min(6, failures + 1);
            if (failures >= 2) time = -1;
            return Math.min(30_000L, 1000L << (failures - 1));
        }
    }

    private long[] readTotals(int uid) throws ReflectiveOperationException {
        if (netStats == null || !netStats.isBinderAlive()) {
            Method getService = Class.forName("android.os.ServiceManager").getDeclaredMethod("getService", String.class);
            netStats = (IBinder) getService.invoke(null, "netstats");
            readMethod = null;
            if (netStats == null) throw new IllegalStateException("netstats service not available");
        }
        if (readMethod == null) {
            Method method = netStats.getClass().getDeclaredMethod("readNetworkStatsUidDetail",
                    int.class, String[].class, int.class);
            method.setAccessible(true);
            readMethod = method;
        }
        Object stats = readMethod.invoke(netStats, uid, null, -1);
        long totalRx = 0, totalTx = 0;
        if (statsSizeMethod == null) {
            statsSizeMethod = CakeReflection.findMethodExact(stats.getClass(), "size");
        }
        int size = (int) statsSizeMethod.invoke(stats);
        Object entry = null;
        for (int i = 0; i < size; i++) {
            if (statsGetValuesMethod != null) {
                entry = statsGetValuesMethod.invoke(stats, i, entry);
            } else {
                Method getValues = CakeReflection.findMethodBestMatch(stats.getClass(), "getValues", i, entry);
                statsGetValuesMethod = getValues;
                entry = getValues.invoke(stats, i, entry);
            }
            if (entryRxBytesField == null || entryTxBytesField == null) {
                entryRxBytesField = CakeReflection.findField(entry.getClass(), "rxBytes");
                entryTxBytesField = CakeReflection.findField(entry.getClass(), "txBytes");
            }
            totalRx += entryRxBytesField.getLong(entry);
            totalTx += entryTxBytesField.getLong(entry);
        }
        return new long[]{totalRx, totalTx};
    }

    public static long[] getSpeed(int uid) {
        NetworkSpeedMonitor monitor = current;
        long[] speed = monitor == null ? null : monitor.speeds.get(uid);
        return speed != null ? speed : new long[]{0, 0};
    }
}
