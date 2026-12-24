package io.github.adkimsm.cirno.services;

import android.os.Handler;
import android.os.SystemClock;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;

import io.github.adkimsm.cirno.entity.AppRecord;
import io.github.adkimsm.cirno.entity.AppState;
import io.github.adkimsm.cirno.entity.ServiceExecutionSnapshot;
import io.github.adkimsm.cirno.log.Log;
import io.github.adkimsm.cirno.log.Diagnostics;
import io.github.adkimsm.cirno.threads.FreezerHandler;
import io.github.adkimsm.cirno.virtuals.ProcessRecord;

/** AMS publishes evidence; only the freezer worker performs recovery. Lock order: AMS -> lock. */
public final class ServiceExecutionEvidence {
    private static final int TARGET_CAPACITY = 256;
    private static volatile ServiceExecutionEvidence installed;
    private final ServiceExecutionAdapter adapter;
    private final long epoch = BackgroundStartRuntime.currentEpoch();
    private final Object lock = new Object();
    private final ServiceExecutionIndex index = new ServiceExecutionIndex();
    private final IdentityHashMap<AppRecord, Query> queries = new IdentityHashMap<>();
    private final IdentityHashMap<AppRecord, Work> work = new IdentityHashMap<>();
    private final Handler freezer = FreezerHandler.handler;
    private final Runnable queryTask = this::drainQueries;
    private final Runnable workTask = this::drainWork;
    private final Runnable rebuildTask = this::rebuild;
    private Handler system;
    private boolean rebuilding, workPosted, queryPosted;
    private volatile long rebuildUntil;
    private long revision, lastWarning = -5_000;

    private record Query(AppState state, Object ams, long until) {}
    private record Work(ServiceExecutionSnapshot snapshot, ServiceExecutionIndex.Entry execution) {}
    private record Scan(List<ServiceExecutionIndex.Entry> entries, long deadline, long pending,
            boolean overflow) {}

    public ServiceExecutionEvidence(ServiceExecutionAdapter adapter) { this.adapter = adapter; }
    public void install() { installed = this; }
    public boolean acceptsEvents() { return installed == this && epoch == BackgroundStartRuntime.currentEpoch(); }

    public void stop() {
        synchronized (lock) {
            if (installed == this) installed = null;
            if (system != null) {
                system.removeCallbacks(queryTask);
                system.removeCallbacks(rebuildTask);
            }
            freezer.removeCallbacks(workTask);
            index.clear(); queries.clear(); work.clear();
        }
    }

    public static void rebuildFromSystem() {
        var evidence = installed;
        if (evidence == null) return;
        synchronized (evidence.lock) {
            if (!evidence.acceptsEvents() || evidence.rebuilding || !evidence.bindHandler()) return;
            evidence.rebuildUntil = SystemClock.elapsedRealtime() + ServiceExecutionIndex.QUERY_MS;
            evidence.rebuilding = evidence.system.post(evidence.rebuildTask);
            if (!evidence.rebuilding) { evidence.rebuildUntil = 0; evidence.warn("重建投递失败"); }
        }
    }

    private boolean bindHandler() {
        if (system != null) return true;
        try {
            Object ams = ActivityManagerService.getInstance();
            if (ams != null) system = adapter.handler(ams);
        } catch (ReflectiveOperationException error) { Diagnostics.warn("服务执行保护: AMS handler 不可读", error); }
        return system != null;
    }

    private Object heldAms() {
        Object ams = ActivityManagerService.getInstance();
        if (ams != null && Thread.holdsLock(ams)) return ams;
        synchronized (lock) { warn("未持有已核验的 AMS 锁"); }
        return null;
    }

    public Runnable beforeBump(Object token) {
        Object ams = heldAms();
        if (ams == null) return null;
        ServiceExecutionIndex.Row before;
        try { before = adapter.capture(ams, token); }
        catch (ReflectiveOperationException | RuntimeException error) { failedCapture(token, "beforeBump", error); return null; }
        return () -> {
            try {
                var after = adapter.capture(ams, token);
                if (ServiceExecutionIndex.newBump(before, after)) observe(after, true);
            } catch (ReflectiveOperationException | RuntimeException error) { failedCapture(token, "afterBump", error); }
        };
    }

    public Runnable beforeDone(Object token, boolean client, int uid, int pid) {
        Object ams = heldAms();
        if (ams == null) return null;
        ServiceExecutionIndex.Row before;
        try { before = adapter.capture(ams, token); }
        catch (ReflectiveOperationException | RuntimeException error) { failedCapture(token, "beforeDone", error); return null; }
        if (before == null || !before.executing()) return null;
        if (client && !before.from(uid, pid)) {
            synchronized (lock) {
                warn("忽略与服务宿主不匹配的回执 caller=" + uid + "/" + pid
                        + " host=" + before.uid() + "/" + before.pid());
            }
            return null;
        }
        return () -> {
            try {
                var after = adapter.capture(ams, token);
                if (!before.sameProcess(after) || !after.executing())
                    serviceGone(token, owner(before), before.sameProcess(after) ? after : null);
                else if (after.nesting() < before.nesting()) observe(after, false);
            } catch (ReflectiveOperationException | RuntimeException error) { failedCapture(token, "afterDone", error); }
        };
    }

    private static ProcessRecord process(ServiceExecutionIndex.Row row) {
        ProcessRecord process = ProcessService.getProcessRecord(row.process());
        return process != null && process.getSystemRecord() == row.process()
                && process.getPid() == row.pid() && process.getRunningUid() == row.uid() ? process : null;
    }

    private static AppRecord owner(ServiceExecutionIndex.Row row) {
        ProcessRecord process = process(row);
        AppRecord owner = process == null ? null : process.peekAppRecord();
        // The exact Cirno record that can freeze the actual process (including isolated hosts).
        return owner != null && owner.getProcessRecords().contains(process)
                && AppService.peek(owner.getPackageName(), owner.getUserId()) == owner ? owner : null;
    }

    private boolean current(AppRecord owner, AppState state) {
        return acceptsEvents() && owner.getAppState() == state
                && AppService.peek(owner.getPackageName(), owner.getUserId()) == owner;
    }

    private void observe(ServiceExecutionIndex.Row row, boolean bump) {
        AppRecord owner = owner(row);
        if (owner == null) return;
        synchronized (lock) {
            AppState state = owner.getAppState();
            if (!current(owner, state)) return;
            var previous = index.get(row.service());
            if (previous != null && previous.owner() != owner) drop(previous);
            var entry = ServiceExecutionIndex.observe(previous, row, owner, state, epoch, bump);
            var snapshot = snapshot(owner);
            if (bump && snapshot.queryUntil() != 0 && SystemClock.elapsedRealtime() >= snapshot.queryUntil()) {
                queries.remove(owner);
                snapshot = new ServiceExecutionSnapshot(state, epoch, snapshot.revision(),
                        snapshot.deadlineUptime(), snapshot.pendingUntil(), 0, false, snapshot.overflow());
                owner.setServiceExecutionSnapshot(snapshot);
            }
            boolean overflow = !index.put(entry) || snapshot.overflow();
            if (overflow) warn("执行索引容量不足，转为按目标复核");
            updateProcessTimeouts(row);
            publish(owner, overflow ? Math.max(snapshot.deadlineUptime(), row.deadline()) : 0,
                    overflow ? Math.max(snapshot.pendingUntil(), row.pendingUntil()) : 0,
                    overflow || snapshot.dirty(), overflow);
            if (overflow) requestQuery(owner);
            if (bump) queueWork(owner, entry);
        }
    }

    private void updateProcessTimeouts(ServiceExecutionIndex.Row row) {
        // Bump/done can change the timeout class for the whole host, not only this service.
        for (var other : index.forProcess(row.process())) {
            var r = other.row();
            if (r.service() == row.service() || !r.sameProcess(row)) continue;
            var updated = new ServiceExecutionIndex.Row(r.service(), r.process(), r.pid(), r.uid(),
                    r.nesting(), r.start(), row.timeout(), row.timeoutPending());
            index.put(ServiceExecutionIndex.observe(other, updated, other.owner(), other.state(),
                    other.epoch(), false));
        }
    }

    public void serviceGone(Object token) {
        Object ams = heldAms();
        if (ams == null) return;
        try {
            var row = adapter.capture(ams, token);
            if (row == null || !row.executing()) serviceGone(token, row == null ? null : owner(row), row);
        } catch (ReflectiveOperationException | RuntimeException error) { failedCapture(token, "serviceGone", error); }
    }

    private void serviceGone(Object token, AppRecord fallback, ServiceExecutionIndex.Row host) {
        synchronized (lock) {
            if (!acceptsEvents()) return;
            var entry = index.get(token);
            AppRecord owner = entry == null ? fallback : (AppRecord) entry.owner();
            if (entry != null) index.remove(token);
            if (owner == null || !current(owner, owner.getAppState())) return;
            if (host != null) updateProcessTimeouts(host);
            var old = snapshot(owner);
            if (old.overflow()) refresh(owner);
            else {
                publish(owner, 0, 0, false, false);
                if (host == null && !index.forOwner(owner).isEmpty()) refresh(owner);
            }
            replaceEndedRecovery(owner, token, null);
        }
    }

    public void processGone(Object raw) {
        processGone(raw, null);
    }

    private void processGone(Object raw, AppRecord fallback) {
        synchronized (lock) {
            if (!acceptsEvents()) return;
            AppRecord owner = fallback;
            for (var entry : index.forProcess(raw)) {
                owner = (AppRecord) entry.owner();
                index.remove(entry.row().service());
            }
            ProcessRecord record = ProcessService.getProcessRecord(raw);
            if (owner == null && record != null && record.getSystemRecord() == raw) owner = record.peekAppRecord();
            if (owner == null) return;
            if (owner.getProcessRecords().isEmpty()) {
                index.removeOwner(owner);
                queries.remove(owner);
                work.remove(owner);
                owner.setServiceExecutionSnapshot(ServiceExecutionSnapshot.EMPTY);
            } else if (current(owner, owner.getAppState())) {
                var old = snapshot(owner);
                if (old.overflow()) refresh(owner);
                else publish(owner, 0, 0, old.dirty() && !index.forOwner(owner).isEmpty(), false);
                replaceEndedRecovery(owner, null, raw);
            }
        }
    }

    public static void onProcessRemoved(ProcessRecord process) {
        var evidence = installed;
        if (evidence != null) evidence.processGone(process.getSystemRecord(), process.peekAppRecord());
    }

    public Runnable beforeTimeoutChange(Object psr) throws IllegalAccessException {
        if (heldAms() == null || !adapter.timeoutPending(psr)) return null;
        return () -> timeoutChanged(psr);
    }

    private void timeoutChanged(Object psr) {
        try {
            if (adapter.timeoutPending(psr)) return;
            Object raw = adapter.hostOf(psr);
            ProcessRecord record = ProcessService.getProcessRecord(raw);
            if (record == null || record.getSystemRecord() != raw) return;
            synchronized (lock) { if (acceptsEvents()) refresh(record.peekAppRecord()); }
        } catch (ReflectiveOperationException error) {
            Diagnostics.warn("服务执行保护: 平台执行超时重排不可读", error);
        }
    }

    private void failedCapture(Object token, String stage, Throwable error) {
        synchronized (lock) {
            if (!acceptsEvents()) return;
            Diagnostics.warn("服务执行保护: 执行证据不可读: " + stage, error);
            var entry = index.get(token);
            if (entry != null) refresh((AppRecord) entry.owner());
        }
    }

    private void drop(ServiceExecutionIndex.Entry entry) {
        index.remove(entry.row().service());
        AppRecord owner = (AppRecord) entry.owner();
        if (current(owner, (AppState) entry.state())) {
            var old = snapshot(owner);
            publish(owner, old.overflow() ? old.deadlineUptime() : 0,
                    old.overflow() ? old.pendingUntil() : 0, old.overflow(), old.overflow());
        }
    }

    private void refresh(AppRecord owner) {
        if (owner == null || !current(owner, owner.getAppState())) return;
        var old = snapshot(owner);
        if (old == ServiceExecutionSnapshot.EMPTY) return;
        // Keep known platform deadlines during reconciliation (e.g. another service in the
        // same host may now use the background timeout). Stop treating them as ACK evidence.
        publish(owner, old.deadlineUptime(), old.pendingUntil(), true, old.overflow());
        requestQuery(owner);
    }

    private ServiceExecutionSnapshot snapshot(AppRecord owner) {
        var result = owner.getServiceExecutionSnapshot();
        return result.matches(owner.getAppState(), epoch) ? result : ServiceExecutionSnapshot.EMPTY;
    }

    private void publish(AppRecord owner, long deadline, long pending, boolean dirty, boolean overflow) {
        AppState state = owner.getAppState();
        for (var entry : index.forOwner(owner)) {
            if (!entry.matches(owner, state, epoch)) continue;
            deadline = Math.max(deadline, entry.row().deadline());
            pending = Math.max(pending, entry.row().pendingUntil());
        }
        var old = snapshot(owner);
        var query = queries.get(owner);
        long until = query != null && query.state() == state ? query.until() : old.queryUntil();
        publish(owner, state, old, deadline, pending, dirty ? until : 0, dirty, overflow);
    }

    private void publish(AppRecord owner, AppState state, ServiceExecutionSnapshot old,
            long deadline, long pending, long queryUntil, boolean dirty, boolean overflow) {
        boolean ended = !dirty && deadline == 0 && pending == 0
                && (old.deadlineUptime() > 0 || old.pendingUntil() > 0);
        owner.setServiceExecutionSnapshot(new ServiceExecutionSnapshot(state, epoch, ++revision,
                deadline, pending, queryUntil, dirty, overflow));
        if (ended) queueWork(owner, null);
    }

    public static void preflightFreeze(AppRecord owner) {
        var evidence = installed;
        if (evidence == null || !evidence.acceptsEvents()) return;
        var snapshot = evidence.snapshot(owner);
        if (!needsPreflight(snapshot)) return;
        synchronized (evidence.lock) { evidence.requestQuery(owner); }
    }

    private static boolean needsPreflight(ServiceExecutionSnapshot snapshot) {
        return snapshot.needsQuery(SystemClock.uptimeMillis());
    }

    public static long remaining(AppRecord owner) {
        var evidence = installed;
        if (evidence == null || !evidence.acceptsEvents()) return 0;
        long now = SystemClock.elapsedRealtime();
        var snapshot = evidence.snapshot(owner);
        return snapshot == ServiceExecutionSnapshot.EMPTY ? Math.max(0, evidence.rebuildUntil - now)
                : snapshot.remaining(SystemClock.uptimeMillis(), now);
    }

    private void requestQuery(AppRecord owner) {
        if (!current(owner, owner.getAppState())) return;
        var old = snapshot(owner);
        if (!needsPreflight(old)) return;
        long now = SystemClock.elapsedRealtime();
        boolean accepted = queries.size() < TARGET_CAPACITY && bindHandler();
        long until = accepted ? now + ServiceExecutionIndex.QUERY_MS : now;
        owner.setServiceExecutionSnapshot(new ServiceExecutionSnapshot(owner.getAppState(), epoch,
                ++revision, old.deadlineUptime(), old.pendingUntil(), until, true, old.overflow()));
        if (!accepted) { warn("执行快照队列不可用，保留已知平台期限"); return; }
        queries.put(owner, new Query(owner.getAppState(), ActivityManagerService.getInstance(), until));
        if (!queryPosted && !(queryPosted = system.post(queryTask))) {
            for (var item : queries.entrySet()) {
                var target = item.getKey();
                var ticket = item.getValue();
                if (current(target, ticket.state())) {
                    var rejected = snapshot(target);
                    target.setServiceExecutionSnapshot(new ServiceExecutionSnapshot(ticket.state(), epoch,
                            ++revision, rejected.deadlineUptime(), rejected.pendingUntil(),
                            now, true, rejected.overflow()));
                }
            }
            queries.clear();
            warn("执行快照投递失败，保留已知平台期限");
        }
    }

    private void drainQueries() {
        IdentityHashMap<AppRecord, Query> pending;
        synchronized (lock) {
            queryPosted = false;
            if (!acceptsEvents()) return;
            pending = new IdentityHashMap<>(queries);
            queries.clear();
        }
        for (var item : pending.entrySet()) scan(item.getKey(), item.getValue(), false);
    }

    private void rebuild() {
        try {
            Object ams = ActivityManagerService.getInstance();
            if (ams == null) return;
            for (AppRecord owner : AppService.getAllRecordsSnapshot()) {
                if (!acceptsEvents()) break;
                if (!owner.getProcessRecords().isEmpty()) scan(owner, new Query(owner.getAppState(), ams,
                        SystemClock.elapsedRealtime() + ServiceExecutionIndex.QUERY_MS), true);
            }
        } finally {
            synchronized (lock) { rebuildUntil = 0; rebuilding = false; }
        }
    }

    private void scan(AppRecord owner, Query request, boolean rebuild) {
        if (!current(owner, request.state()) || request.ams() == null) return;
        try {
            // One target per short AMS acquisition. Merge while it is still held: no newer
            // platform event can land between capture and publication.
            synchronized (request.ams()) {
                synchronized (lock) {
                    if (!current(owner, request.state()) || ActivityManagerService.getInstance() != request.ams()
                            || (!rebuild && snapshot(owner).queryUntil() != request.until())) return;
                    long elapsed = SystemClock.elapsedRealtime();
                    if (elapsed >= request.until()) { warn("执行快照超时，保留已知平台期限"); return; }
                    Scan result = collect(owner, request);
                    if (!current(owner, request.state()) || SystemClock.elapsedRealtime() >= request.until()) {
                        warn("丢弃过期执行快照，保留已知平台期限"); return;
                    }
                    var old = snapshot(owner);
                    index.removeOwner(owner);
                    boolean overflow = result.overflow();
                    for (var entry : result.entries()) if (!index.put(entry)) overflow = true;
                    publish(owner, request.state(), old, result.deadline(), result.pending(), 0, false, overflow);
                    if (overflow) warn("执行快照超过索引容量，保留可核验的平台期限");
                    for (var entry : result.entries()) {
                        if (live(entry)) { queueWork(owner, entry); break; }
                    }
                }
            }
        } catch (ReflectiveOperationException | RuntimeException error) {
            synchronized (lock) {
                if (acceptsEvents()) Diagnostics.warn("服务执行保护: 执行快照不可读，保留已知平台期限",
                        owner.getPackageName() + " user=" + owner.getUserId(), error);
            }
        }
    }

    private Scan collect(AppRecord owner, Query request) throws ReflectiveOperationException {
        List<ServiceExecutionIndex.Entry> entries = new ArrayList<>();
        long[] maxima = {0, 0};
        boolean[] overflow = {false};
        long now = SystemClock.uptimeMillis();
        long scanEnd = Math.min(request.until(), SystemClock.elapsedRealtime() + 16);
        for (ProcessRecord process : owner.getProcessRecords()) {
            if (SystemClock.elapsedRealtime() >= scanEnd)
                throw new IllegalStateException("执行快照超过短锁预算");
            Object raw = process.getSystemRecord();
            if (process.isDeathProcess() || ProcessService.getProcessRecord(raw) != process) continue;
            boolean complete = adapter.snapshot(raw, token -> {
                if (SystemClock.elapsedRealtime() >= scanEnd) return false;
                try {
                    var row = adapter.capture(request.ams(), token);
                    if (row == null || !row.executing() || row.process() != raw) return true;
                    var entry = ServiceExecutionIndex.observe(index.get(token), row, owner, request.state(),
                            epoch, false);
                    if (row.deadline() <= now && row.pendingUntil() <= now) return true;
                    maxima[0] = Math.max(maxima[0], row.deadline());
                    maxima[1] = Math.max(maxima[1], row.pendingUntil());
                    if (entries.size() < ServiceExecutionIndex.CAPACITY) entries.add(entry);
                    else overflow[0] = true;
                    return true;
                } catch (ReflectiveOperationException error) { throw new IllegalStateException(error); }
            });
            if (!complete) throw new IllegalStateException("执行快照超过截止时间");
        }
        return new Scan(entries, maxima[0], maxima[1], overflow[0]);
    }

    private static boolean live(ServiceExecutionIndex.Entry entry) {
        return entry.row().deadline() > SystemClock.uptimeMillis()
                || entry.row().pendingUntil() > SystemClock.uptimeMillis();
    }

    private void queueWork(AppRecord owner, ServiceExecutionIndex.Entry execution) {
        if (!work.containsKey(owner) && work.size() >= TARGET_CAPACITY) { warn("服务恢复队列已满"); return; }
        work.put(owner, new Work(snapshot(owner), execution));
        if (!workPosted && !(workPosted = freezer.post(workTask))) {
            work.clear();
            warn("服务恢复投递失败");
        }
    }

    private void replaceEndedRecovery(AppRecord owner, Object token, Object raw) {
        var queued = work.get(owner);
        if (queued == null || queued.execution() == null) return;
        var row = queued.execution().row();
        if (row.service() != token && row.process() != raw) return;
        work.remove(owner);
        for (var candidate : index.forOwner(owner)) {
            if (canRecover(owner, candidate)) { queueWork(owner, candidate); return; }
        }
    }

    private void drainWork() {
        IdentityHashMap<AppRecord, Work> pending;
        synchronized (lock) {
            workPosted = false;
            if (!acceptsEvents()) return;
            pending = new IdentityHashMap<>(work);
            work.clear();
        }
        for (var item : pending.entrySet()) {
            var owner = item.getKey();
            var request = item.getValue();
            try {
                synchronized (owner) {
                    if (!current(owner, request.snapshot().state())) continue;
                    var execution = request.execution();
                    if (execution == null) {
                        if (snapshot(owner) == request.snapshot()) {
                            FreezerHandler.sendServiceExecutionEndedFreezeMessage(owner, "服务执行结束");
                        }
                        continue;
                    }
                    synchronized (lock) {
                        var current = index.get(execution.row().service());
                        if (current == null && snapshot(owner).revision() == request.snapshot().revision()
                                && request.snapshot().overflow()) current = execution;
                        if (!canRecover(owner, current) || current.dispatch() != execution.dispatch()
                                || !current.row().sameProcess(execution.row())) continue;
                        execution = current;
                    }
                    try {
                        if (owner.isFrozen()) {
                            FreezerService.thaw(owner, "服务执行保护");
                            ProcessRecord target = process(execution.row());
                            if (target != null && target.isFrozen()) {
                                synchronized (lock) { if (acceptsEvents()) warn("服务宿主仍冻结，未完成恢复"); }
                            }
                        }
                    } finally {
                        if (current(owner, request.snapshot().state())) {
                            long remaining = remaining(owner);
                            if (remaining > 0)
                                FreezerHandler.sendTemporaryFreezeMessageIfAbsent(owner,
                                    Math.min(remaining, Math.max(1, FreezerHandler.getFreezeDelayMs())),
                                    "服务执行保护到期");
                        }
                    }
                }
            } catch (Throwable error) {
                synchronized (lock) {
                    if (acceptsEvents()) Diagnostics.warn("服务执行保护: 恢复失败",
                            owner.getPackageName() + " user=" + owner.getUserId(), error);
                }
            }
        }
    }

    private boolean canRecover(AppRecord owner, ServiceExecutionIndex.Entry entry) {
        return entry != null && entry.matches(owner, owner.getAppState(), epoch)
                && live(entry) && owner(entry.row()) == owner;
    }

    private void warn(String reason) {
        long now = SystemClock.elapsedRealtime();
        if (now - lastWarning < 5_000) return;
        lastWarning = now;
        Log.w("服务执行保护: " + reason);
    }
}
