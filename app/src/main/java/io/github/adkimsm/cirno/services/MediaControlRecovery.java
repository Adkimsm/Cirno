package io.github.adkimsm.cirno.services;

import android.os.SystemClock;

import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

import io.github.adkimsm.cirno.entity.AppRecord;
import io.github.adkimsm.cirno.entity.AppState;
import io.github.adkimsm.cirno.log.Log;
import io.github.adkimsm.cirno.log.Diagnostics;
import io.github.adkimsm.cirno.threads.FreezerHandler;
import io.github.adkimsm.cirno.virtuals.ProcessRecord;

/** Existing media-control compatibility recovery; never grants component-start permission. */
public final class MediaControlRecovery {
    private static final int CAPACITY = 256;
    private static final Object LOCK = new Object();
    private static final Map<AppRecord, Request> REQUESTS = new IdentityHashMap<>();
    private static boolean running;
    private static long lastWarning;

    private MediaControlRecovery() {}

    public static void start() {
        // Initialize the existing worker outside platform media locks, not on the first control.
        FreezerHandler.handler.getLooper();
        synchronized (LOCK) {
            running = true;
        }
    }

    public static void stopForHotReload() {
        synchronized (LOCK) {
            running = false;
            for (Request request : REQUESTS.values())
                BackgroundStartProtection.cancel(request.lease);
            REQUESTS.clear();
        }
    }

    public static void onProcessRemoved(AppRecord record, ProcessRecord process) {
        synchronized (LOCK) {
            Request request = REQUESTS.get(record);
            if (request != null && request.owner == process) {
                // Retain the queued slot until drained. A replacement owner can reuse it;
                // repeated deaths must not accumulate unbounded stale worker runnables.
                BackgroundStartProtection.cancel(request.lease);
            }
        }
    }

    /** No PM lookup, AppRecord monitor, thaw I/O or waiting on the media thread. */
    public static void request(String packageName, int userId, int uid, int ownerPid) {
        AppRecord record = AppService.peek(packageName, userId);
        if (record == null || record.getUid() != uid)
            return;
        AppState state = record.getAppState();
        List<ProcessRecord> processes = List.copyOf(record.getProcessRecords());
        ProcessRecord owner = null;
        for (ProcessRecord process : processes) {
            if (process.getPid() == ownerPid && process.getRunningUid() == uid) {
                owner = process;
                break;
            }
        }
        if (owner == null || ownerPid <= 0)
            return;

        synchronized (LOCK) {
            if (!running)
                return;
            long epoch = BackgroundStartRuntime.currentEpoch();
            BackgroundStartRuntime.State runtime = BackgroundStartRuntime.currentState();
            if (runtime == BackgroundStartRuntime.State.STOPPING
                    || runtime == BackgroundStartRuntime.State.STOPPED)
                return;
            Request previous = REQUESTS.get(record);
            if (previous == null && REQUESTS.size() >= CAPACITY) {
                warn("媒体恢复队列已满");
                return;
            }
            BackgroundStartProtection.Lease lease = BackgroundStartProtection.acquire(
                    packageName, userId, record, state, epoch, BackgroundStartProtection.Kind.MEDIA);
            if (lease == null) {
                warn("媒体恢复保护登记失败");
                return;
            }
            Request request = new Request(record, state, owner, ownerPid, epoch, lease);
            REQUESTS.put(record, request);
            // One pending task per owner; newer real controls replace evidence, not queued tasks.
            if (previous == null) {
                boolean posted = false;
                try {
                    posted = FreezerHandler.handler.post(() -> recover(record));
                } finally {
                    if (!posted) {
                        REQUESTS.remove(record);
                        BackgroundStartProtection.cancel(lease);
                        warn("媒体恢复投递失败");
                    }
                }
            }
        }
    }

    private static void recover(AppRecord record) {
        Request request;
        synchronized (LOCK) {
            request = REQUESTS.remove(record);
        }
        if (request == null)
            return;
        // Only the freezer worker takes the AppRecord monitor. Recheck inside that monitor.
        synchronized (record) {
            try {
                if (!isCurrent(request)) {
                    BackgroundStartProtection.cancel(request.lease);
                    return;
                }
                long remaining = request.lease.expiresAt() - SystemClock.elapsedRealtime();
                FreezerService.temporaryUnfreezeIfNeed(record, "媒体按键", remaining);
            } catch (Throwable error) {
                BackgroundStartProtection.cancel(request.lease);
                FreezerHandler.handler.post(() -> {
                    try {
                        synchronized (record) {
                            if (request.epoch == BackgroundStartRuntime.currentEpoch()
                                    && record.getAppState() == request.state
                                    && AppService.peek(record.getPackageName(), record.getUserId()) == record)
                                FreezerService.freezer(record, "媒体恢复失败补冻");
                        }
                    } catch (Throwable failure) {
                        Diagnostics.warn("媒体恢复失败后的补冻失败",
                                record.getPackageName() + " user=" + record.getUserId(), failure);
                    }
                });
                Log.e("媒体异步恢复失败", error);
            }
        }
    }

    private static boolean isCurrent(Request request) {
        AppRecord record = request.record;
        return matches(request.epoch, BackgroundStartRuntime.currentEpoch(),
                request.lease.expiresAt(), SystemClock.elapsedRealtime(), record,
                AppService.peek(record.getPackageName(), record.getUserId()), request.state,
                record.getAppState(), request.pid, request.owner.getPid(), record.getUid(),
                request.owner.getRunningUid())
                && record.getProcessRecords().stream().anyMatch(process -> process == request.owner)
                && BackgroundStartRuntime.currentState() != BackgroundStartRuntime.State.STOPPING
                && BackgroundStartRuntime.currentState() != BackgroundStartRuntime.State.STOPPED;
    }

    static boolean matches(long epoch, long currentEpoch, long expiresAt, long now,
            Object record, Object currentRecord, Object state, Object currentState,
            int pid, int currentPid, int uid, int currentUid) {
        return epoch == currentEpoch && now < expiresAt && record != null
                && record == currentRecord && state != null && state == currentState
                && pid > 0 && pid == currentPid && uid == currentUid;
    }

    public static void warn(String reason) {
        try {
            synchronized (LOCK) {
                long now = SystemClock.elapsedRealtime();
                if (now - lastWarning < 5_000L)
                    return;
                lastWarning = now;
                Log.w(reason);
            }
        } catch (Throwable ignored) {
            // Replacement callbacks must still invoke the platform method if diagnostics fail.
        }
    }

    private record Request(AppRecord record, AppState state, ProcessRecord owner, int pid,
            long epoch, BackgroundStartProtection.Lease lease) {}
}
