package io.github.adkimsm.cirno.services;

import android.content.pm.ComponentInfo;
import android.content.pm.ApplicationInfo;
import android.os.SystemClock;
import android.os.UserHandle;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import io.github.adkimsm.cirno.entity.AppRecord;
import io.github.adkimsm.cirno.entity.AppState;
import io.github.adkimsm.cirno.log.Diagnostics;
import io.github.adkimsm.cirno.log.Log;
import io.github.adkimsm.cirno.threads.FreezerHandler;
import io.github.adkimsm.cirno.virtuals.ProcessRecord;

/** Recovery for a verified visible caller, separate from component authorization. */
public final class ComponentStartRecovery {
    private static final Map<Owner, List<Request>> PENDING = new HashMap<>();
    private static boolean running;
    private static long lastWarning;
    private record Owner(String packageName, int user, BackgroundStartProtection.Kind kind) {}
    private record Process(ProcessRecord record, int pid) {}
    private record Request(AppRecord record, AppState state, List<Process> processes,
                           BackgroundStartProtection.Lease lease) {}

    private ComponentStartRecovery() {}

    public static void start() {
        FreezerHandler.handler.getLooper();
        synchronized (PENDING) { running = true; }
    }

    public static void stop() {
        synchronized (PENDING) {
            running = false;
            PENDING.values().forEach(requests -> requests.forEach(request -> BackgroundStartProtection.cancel(request.lease())));
            PENDING.clear();
        }
    }

    public static BackgroundStartProtection.Lease request(ComponentInfo info, BackgroundStartProtection.Kind kind) {
        if (info == null || info.applicationInfo == null || info.applicationInfo.uid < 0
                || info.packageName == null || !info.packageName.equals(info.applicationInfo.packageName)) return null;
        return request(info.applicationInfo, kind);
    }

    public static BackgroundStartProtection.Lease request(ApplicationInfo info, BackgroundStartProtection.Kind kind) {
        return request(info, kind, Long.MAX_VALUE);
    }

    public static BackgroundStartProtection.Lease request(ApplicationInfo info, BackgroundStartProtection.Kind kind, long deadline) {
        if (info == null || info.uid < 0 || info.packageName == null) return null;
        int uid = info.uid;
        int user = UserHandle.getUserHandleForUid(uid).hashCode();
        AppRecord record = AppService.peek(info.packageName, user);
        if (record != null && record.getUid() != uid) return null;
        AppState state = record == null ? null : record.getAppState();
        List<Process> processes = new ArrayList<>();
        if (record != null) for (ProcessRecord process : record.getProcessRecords())
            processes.add(new Process(process, process.getPid()));
        Owner owner = new Owner(info.packageName, user, kind);
        synchronized (PENDING) {
            var runtime = BackgroundStartRuntime.currentState();
            if (!running || runtime == BackgroundStartRuntime.State.STOPPING || runtime == BackgroundStartRuntime.State.STOPPED)
                return null;
            if (!PENDING.containsKey(owner) && PENDING.size() >= 256) {
                warnLocked("组件启动恢复队列已满");
                return null;
            }
            var lease = BackgroundStartProtection.acquireUntil(info.packageName, user, uid, record, state,
                    BackgroundStartRuntime.currentEpoch(), kind, deadline);
            if (lease == null) return null;
            if (record == null) return lease; // ProcessService attaches the actual instance later.
            var request = new Request(record, state, processes, lease);
            var previous = PENDING.get(owner);
            if (previous != null) {
                previous.removeIf(value -> !BackgroundStartProtection.isCurrent(value.lease()));
                previous.add(request);
                return lease;
            }
            var batch = new ArrayList<Request>();
            batch.add(request);
            PENDING.put(owner, batch);
            boolean posted = false;
            try { posted = FreezerHandler.handler.post(() -> recover(owner)); }
            finally {
                if (!posted) {
                    PENDING.remove(owner, batch);
                    BackgroundStartProtection.cancel(lease);
                    warnLocked("组件启动恢复投递失败");
                }
            }
            return posted ? lease : null;
        }
    }

    public static void cancel(BackgroundStartProtection.Lease lease) {
        if (!BackgroundStartProtection.cancel(lease)) return;
        // Cancellation schedules normal policy; it never performs I/O on the platform thread.
        FreezerHandler.handler.post(() -> {
            AppRecord record = lease.currentRecord();
            if (record != null) FreezerHandler.sendFreezeMessageIgnoreMessages(record, "组件保护取消");
        });
    }

    private static void recover(Owner owner) {
        List<Request> requests;
        synchronized (PENDING) { requests = PENDING.remove(owner); }
        if (requests == null) return;
        for (var request : requests) recover(owner, request);
    }

    private static void recover(Owner owner, Request request) {
        AppRecord record = request.record();
        synchronized (record) {
            try {
                if (!BackgroundStartProtection.isCurrent(request.lease()) || record.getAppState() != request.state()
                        || AppService.peek(owner.packageName(), owner.user()) != record) return;
                for (ProcessRecord actual : record.getProcessRecords()) {
                    int pid = actual.getPid();
                    if (pid > 0 && (ProcessService.getProcessRecord(actual.getProcessName(), actual.getRunningUid()) != actual
                            || request.processes().stream().noneMatch(process -> process.record() == actual
                            && process.pid() == pid))) {
                        BackgroundStartProtection.cancel(request.lease());
                        return;
                    }
                }
                if (record.getProcessRecords().stream().anyMatch(process -> !process.isDeathProcess() && process.isFrozen())) {
                    record.setFrozen(true);
                    FreezerService.thaw(record, "组件启动(" + owner.kind() + ")");
                }
                if (record.isFrozen()) BackgroundStartProtection.cancel(request.lease());
            } catch (Throwable error) {
                BackgroundStartProtection.cancel(request.lease());
                Diagnostics.warn("组件启动异步恢复失败", owner.packageName() + " user=" + owner.user()
                        + " kind=" + owner.kind(), error);
            } finally {
                if (request.lease().isSameEpoch() && AppService.peek(owner.packageName(), owner.user()) == record
                        && record.getAppState() == request.state())
                    FreezerHandler.sendTemporaryFreezeMessage(record,
                            Math.max(0, request.lease().expiresAt() - SystemClock.elapsedRealtime()),
                            "组件保护到期(" + owner.kind() + ")");
            }
        }
    }

    private static void warnLocked(String message) {
        long now = SystemClock.elapsedRealtime();
        if (now - lastWarning < 5_000L) return;
        lastWarning = now;
        Log.w(message);
    }
}
