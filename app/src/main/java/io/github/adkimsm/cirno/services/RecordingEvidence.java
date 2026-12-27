package io.github.adkimsm.cirno.services;

import android.os.IBinder;
import android.os.SystemClock;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import io.github.adkimsm.cirno.configs.checkers.AppConfigs;
import io.github.adkimsm.cirno.entity.AppRecord;
import io.github.adkimsm.cirno.entity.RecordingEvidenceSnapshot;
import io.github.adkimsm.cirno.log.Log;
import io.github.adkimsm.cirno.log.Diagnostics;
import io.github.adkimsm.cirno.threads.FreezerHandler;
import io.github.adkimsm.cirno.threads.Handlers;
import io.github.adkimsm.cirno.virtuals.ProcessRecord;

/** Bounded recording evidence. LOCK never encloses platform queries or AppRecord long locks. */
public final class RecordingEvidence {
    private static final Object LOCK = new Object();
    private static final IdentityHashMap<AppRecord, Boolean> PUBLISHED = new IdentityHashMap<>();
    private static final IdentityHashMap<AppRecord, RecordingEvidenceSnapshot> RECOVERY = new IdentityHashMap<>();
    private static final Set<Object> DEAD = java.util.Collections.newSetFromMap(new IdentityHashMap<>());
    private static final Set<Integer> UNKNOWN_UIDS = new HashSet<>();
    private static boolean allUnknown;
    private static RecordingIndex index = new RecordingIndex();
    private static RecordingAdapter adapter;
    private static Object monitor;
    private static boolean running, posted, recoveryPosted, queryExpired, skipOwnedQueries;
    private static long generation, revision, querySerial, lastWarning;
    private static Runnable tick, watchdog, queryWorker;
    private static final long QUERY_MS = 1_500L;

    static class QueryScheduler {
        long now() { return SystemClock.elapsedRealtime(); }
        boolean postAudio(Runnable task, long delay) { return Handlers.audio.postDelayed(task, delay); }
        void cancelAudio(Runnable task) { Handlers.audio.removeCallbacks(task); }
        boolean postWorker(Runnable task) { return Handlers.audioQuery.post(task); }
        void cancelWorker(Runnable task) { Handlers.audioQuery.removeCallbacks(task); }
        List<RecordingIndex.Row> snapshot(RecordingAdapter adapter, Object source)
                throws ReflectiveOperationException { return adapter.snapshot(source); }
        String[] getPackagesForUid(int uid) { return ActivityManagerService.getPackagesForUid(uid); }
    }

    static QueryScheduler scheduler = new QueryScheduler();

    static RecordingIndex indexForTest() {
        return index;
    }

    static Set<Object> deadSetForTest() {
        return DEAD;
    }

    static void setAllUnknownForTest(boolean value) {
        allUnknown = value;
    }

    static Set<Integer> unknownUidsForTest() {
        return UNKNOWN_UIDS;
    }

    private RecordingEvidence() {}

    public static void start() {
        synchronized (LOCK) { generation++; running = false; }
    }

    public static void ready(RecordingAdapter verified, boolean skipOwnedQueries) {
        synchronized (LOCK) {
            adapter = verified;
            running = true;
            RecordingEvidence.skipOwnedQueries = skipOwnedQueries;
        }
    }

    public static long generation() { synchronized (LOCK) { return generation; } }
    public static boolean running() { synchronized (LOCK) { return running; } }

    public static Object clientIdentity(int riid) {
        synchronized (LOCK) {
            for (RecordingIndex.Entry entry : index.snapshot())
                if (entry.riid == riid) return entry.identity;
            return null;
        }
    }

    public static void stopForHotReload() {
        synchronized (LOCK) {
            running = false; generation++; querySerial++;
            if (tick != null) scheduler.cancelAudio(tick);
            tick = null;
            if (queryWorker != null) scheduler.cancelWorker(queryWorker);
            clearQueryLocked();
            index = new RecordingIndex();
            PUBLISHED.clear(); RECOVERY.clear();
            DEAD.clear();
            UNKNOWN_UIDS.clear(); allUnknown = false;
            posted = recoveryPosted = false;
            adapter = null; monitor = null;
            skipOwnedQueries = false;
        }
    }

    /** Read-only process cache; never queries packages or creates records on a Binder hot path. */
    public static RecordingIndex.Owner owner(int uid, int pid) {
        RecordingIndex.Owner result = null;
        for (AppRecord record : AppService.peekByUid(uid)) {
            for (ProcessRecord process : record.getProcessRecords()) {
                if (pid <= 0 || process.getPid() != pid || process.getRunningUid() != uid) continue;
                try {
                    Object raw = LocationRegistrationAdapter.field(process, "instance");
                    Object packages = LocationRegistrationAdapter.field(raw, "mPkgList");
                    String[] names = packageNames(packages);
                    if (names == null || names.length != 1 || !names[0].equals(record.getPackageName()))
                        return null;
                } catch (ReflectiveOperationException error) {
                    Diagnostics.warn("录音 owner 读取失败", "uid=" + uid + " pid=" + pid, error);
                    return null;
                }
                if (result != null) return null; // Ambiguous shared process, not all UID packages.
                result = new RecordingIndex.Owner(uid, pid, record, record.getAppState(), process);
            }
        }
        return result;
    }

    static String[] packageNames(Object packages) throws ReflectiveOperationException {
        java.lang.reflect.Method method;
        try {
            method = LocationRegistrationAdapter.findMethod(packages.getClass(), "getPackageList");
        } catch (NoSuchMethodException ignored) {
            method = LocationRegistrationAdapter.findMethod(packages.getClass(), "getPackageNames");
        }
        if (method.getReturnType() != String[].class)
            throw new NoSuchMethodException("Expected String[] from " + method);
        return (String[]) method.invoke(packages);
    }

    public static void tracked(Object source, RecordingIndex.Row row, RecordingIndex.Owner owner,
            int uid, long expected) {
        synchronized (LOCK) {
            if (!running || expected != generation || row.token() == null
                    || !((IBinder) row.token()).isBinderAlive()) return;
            monitor = source;
            RecordingIndex.Entry previous = index.get(row.identity());
            if (previous != null && previous.uid < 0) index.remove(row.identity());
            if (!index.put(withUid(row, uid), owner)) unknownLocked(uid);
            revision++;
            postLocked();
        }
    }

    public static void captureFailed(String stage, Throwable error) {
        try {
            synchronized (LOCK) {
                if (!running) return;
                // Existing snapshots already have a fixed last-trusted deadline.
                Diagnostics.warn("录音回调证据不可读，等待有界可信快照: " + stage, error);
                requestQueryLocked();
            }
        } catch (Throwable ignored) { /* Never replace a successful framework result. */ }
    }

    /** Called while the original updateSnapshot lock still owns this exact RecordingState. */
    public static void updated(Object source, Object before, RecordingIndex.Row after,
            int event, int riid, boolean nativeConfiguration, RecordingRequestScope request,
            long expected) {
        synchronized (LOCK) {
            if (!running || generation != expected) return;
            monitor = source;
            if (before != null && after == null) DEAD.remove(before);
            if (after != null && DEAD.contains(after.identity())) return;
            if (before != null && (after == null || event == 3)) index.remove(before);
            if (after != null && event != 3) {
                RecordingIndex.Entry old = index.get(after.identity());
                if (nativeConfiguration) {
                    if (old != null && after.uid() != old.uid) index.remove(after.identity());
                    if (event == 0 || event == 1 || event == 2) {
                        if ((!after.active() || after.silenced()
                                || (!allUnknown && !UNKNOWN_UIDS.contains(after.uid())))
                                && !index.configuration(after, old == null ? null : old.owner, true, now()))
                            unknownLocked(after.uid());
                    }
                } else {
                    if (event == 1 && !after.active()) index.expire(after.identity());
                    if (event == 0) {
                        boolean matches = RecordingIndex.requestMatches(request, after.identity(), riid, expected);
                        int uid = old != null ? old.uid : after.uid();
                        if (uid < 0 && matches && request.owner != null) uid = request.owner.uid();
                        if (!allUnknown && !UNKNOWN_UIDS.contains(uid)) {
                            if (!index.put(withUid(after, uid), old == null ? null : old.owner))
                                unknownLocked(uid);
                            // No registration identity/sender means no grace, but also no later
                            // promotion of this client-mutated cached config by a platform scan.
                            index.client(after.identity(), matches ? request.owner : null, 0, now());
                        }
                    }
                }
            }
            revision++;
            postLocked();
        }
    }

    public static void changed(Object source) {
        synchronized (LOCK) {
            if (!running) return;
            monitor = source; revision++;
            requestQueryLocked();
        }
    }

    /** AudioService owns the local monitor; this reference comes from its hooked instance field. */
    public static void monitorAvailable(Object source) {
        synchronized (LOCK) {
            if (!running || source == null) return;
            monitor = source;
            revision++;
            requestQueryLocked();
        }
    }

    public static void audioServerDied(Object source) {
        synchronized (LOCK) {
            if (!running) return;
            monitor = source;
            // The successful platform method removes precisely the server-managed states.
            for (RecordingIndex.Entry entry : index.snapshot()) {
                if (entry.token == null) {
                    index.remove(entry.identity); DEAD.remove(entry.identity);
                }
            }
            revision++;
            postLocked(); requestQueryLocked();
        }
    }

    public static void onSystemReady() {
        synchronized (LOCK) {
            if (running) requestQueryLocked();
        }
    }

    public static void onProcessRemoved(ProcessRecord process) {
        synchronized (LOCK) {
            if (!running) return;
            for (RecordingIndex.Entry entry : index.snapshot()) {
                if (entry.owner != null && (entry.owner.process() == process
                        || (entry.owner.process() == null && !current(entry.owner)))) {
                    DEAD.add(entry.identity);
                    index.expire(entry.identity);
                }
            }
            revision++;
            postLocked(); requestQueryLocked();
        }
    }

    public static void onConfigurationChanged() {
        synchronized (LOCK) {
            if (!running) return;
            // Reconcile only recording owners, not the whole process list.
            for (AppRecord record : PUBLISHED.keySet())
                scheduleRecoveryLocked(record, record.getRecordingEvidenceSnapshot());
            requestQueryLocked();
        }
    }

    public static boolean isExempt(AppRecord record) {
        synchronized (LOCK) {
            return running && record.getRecordingEvidenceSnapshot().matches(record.getAppState(),
                    BackgroundStartRuntime.currentEpoch(), now());
        }
    }

    public static long remainingMs(AppRecord record) {
        return Math.max(1, record.getRecordingEvidenceSnapshot().expiresAt() - now());
    }

    private static long now() { return scheduler.now(); }

    private static RecordingIndex.Row withUid(RecordingIndex.Row row, int uid) {
        return new RecordingIndex.Row(row.identity(), row.riid(), row.token(), uid, row.port(),
                row.active(), row.silenced(), row.configured());
    }

    private static boolean current(RecordingIndex.Owner owner) {
        if (owner == null || !(owner.record() instanceof AppRecord record)) return false;
        if (AppService.peek(record.getPackageName(), record.getUserId()) != record
                || record.getAppState() != owner.state() || record.getUid() != owner.uid()) return false;
        // UID-only audioserver evidence deliberately has no PID/process claim.
        if (owner.process() == null) return owner.pid() == -1 && !record.getProcessRecords().isEmpty();
        ProcessRecord process = (ProcessRecord) owner.process();
        return process.getPid() == owner.pid() && process.getRunningUid() == owner.uid()
                && record.getProcessRecords().stream().anyMatch(candidate -> candidate == process);
    }

    private static boolean canSkipOwnerLocked(RecordingIndex.Row row,
            RecordingIndex.Entry entry) {
        if (entry == null || DEAD.contains(row.identity())) return false;
        RecordingIndex.Owner owner = entry.owner;
        if (owner == null || row.uid() < 0 || row.uid() != entry.uid
                || row.uid() != owner.uid()) return false;
        if (owner.pid() <= 0 || !(owner.process() instanceof ProcessRecord)) return false;
        return current(owner);
    }

    private record SkippedRow(RecordingIndex.Row row, RecordingIndex.Entry entry,
            RecordingIndex.Owner owner) {}

    private static boolean skipStillValidLocked(SkippedRow item) {
        RecordingIndex.Entry entry = index.get(item.row.identity());
        return entry == item.entry && entry != null && entry.owner == item.owner
                && !allUnknown && !UNKNOWN_UIDS.contains(item.row.uid())
                && canSkipOwnerLocked(item.row, entry);
    }

    private static void postLocked() {
        if (posted) return;
        posted = true;
        long expected = generation;
        if (!scheduler.postAudio(() -> {
            synchronized (LOCK) {
                if (!running || generation != expected) return;
                posted = false;
                try { publishLocked(); }
                catch (Throwable error) { Diagnostics.warn("录音证据合并失败，保留有界快照", error); }
            }
        }, 0)) { posted = false; warn("录音证据任务投递失败"); }
    }

    private static void publishLocked() {
        long time = now();
        IdentityHashMap<AppRecord, Long> deadlines = new IdentityHashMap<>();
        IdentityHashMap<AppRecord, Set<Integer>> ids = new IdentityHashMap<>();
        for (RecordingIndex.Entry entry : index.snapshot()) {
            if (!current(entry.owner)) continue;
            if (entry.token instanceof IBinder binder && !binder.isBinderAlive()) {
                index.remove(entry.identity); DEAD.remove(entry.identity); continue;
            }
            long deadline = entry.deadline();
            if (deadline <= time) continue;
            AppRecord record = (AppRecord) entry.owner.record();
            deadlines.merge(record, deadline, Math::max);
            if (entry.riid != -1) ids.computeIfAbsent(record, ignored -> new HashSet<>()).add(entry.riid);
        }
        IdentityHashMap<AppRecord, Boolean> records = new IdentityHashMap<>(PUBLISHED);
        deadlines.keySet().forEach(record -> records.put(record, true));
        for (AppRecord record : records.keySet()) {
            if (AppService.peek(record.getPackageName(), record.getUserId()) != record) {
                PUBLISHED.remove(record); continue;
            }
            long deadline = deadlines.getOrDefault(record, 0L);
            RecordingEvidenceSnapshot old = record.getRecordingEvidenceSnapshot();
            boolean changed = old.appState() != record.getAppState()
                    || old.epoch() != BackgroundStartRuntime.currentEpoch() || old.expiresAt() != deadline;
            RecordingEvidenceSnapshot snapshot = changed ? new RecordingEvidenceSnapshot(
                    record.getAppState(), BackgroundStartRuntime.currentEpoch(), ++revision, deadline) : old;
            record.setRecordingEvidenceSnapshot(snapshot);
            record.getAppState().replaceRecordingSnapshot(ids.getOrDefault(record, Set.of()), deadline > time);
            if (deadline > time) PUBLISHED.put(record, true);
            else PUBLISHED.remove(record);
            // Refresh pending work as well, so an older snapshot cannot consume the latest task.
            boolean transition = old.appState() != snapshot.appState() || old.epoch() != snapshot.epoch()
                    || (old.expiresAt() > time) != (deadline > time)
                    || (old.expiresAt() > 0 && deadline == 0);
            if (transition || RECOVERY.containsKey(record)) scheduleRecoveryLocked(record, snapshot);
        }
        if (tick != null) scheduler.cancelAudio(tick);
        tick = null;
        if (!PUBLISHED.isEmpty()) {
            long next = Math.min(750L, deadlines.values().stream().mapToLong(value -> value - time).min().orElse(750));
            long expected = generation;
            tick = () -> onTick(expected);
            if (!scheduler.postAudio(tick, Math.max(1, next))) tick = null;
        }
    }

    static void onTick(long expected) {
        synchronized (LOCK) {
            if (!running || generation != expected) return;
            postLocked(); requestQueryLocked();
        }
    }

    private static void requestQueryLocked() {
        requestQueryLocked(false, false);
    }

    private static void clearQueryLocked() {
        if (watchdog != null) scheduler.cancelAudio(watchdog);
        queryWorker = watchdog = null;
        queryExpired = false;
    }

    private static void requestQueryLocked(boolean timeoutRetried, boolean raceRetried) {
        if (queryWorker != null || monitor == null) return;
        long expected = generation, serial = ++querySerial;
        long deadline = now() + QUERY_MS;
        queryWorker = () -> query(expected, serial, deadline, timeoutRetried, raceRetried);
        watchdog = () -> {
            synchronized (LOCK) {
                if (!running || generation != expected || serial != querySerial || queryWorker == null) return;
                // Invalidate the result, but keep the slot until this worker actually exits.
                queryExpired = true;
                postLocked(); // Published deadlines expire independently of this worker.
                warn("录音查询超时，丢弃本轮结果");
            }
        };
        if (!scheduler.postAudio(watchdog, QUERY_MS) || !scheduler.postWorker(queryWorker)) {
            clearQueryLocked();
            warn("录音查询投递失败");
        }
    }

    private static void query(long expected, long serial, long deadline,
            boolean timeoutRetried, boolean raceRetried) {
        boolean raced = false;
        boolean accepted = false;
        String stage = "初始化";
        try {
            RecordingAdapter currentAdapter;
            Object source;
            long capturedRevision;
            synchronized (LOCK) {
                if (!running || generation != expected || querySerial != serial || queryExpired
                        || !RecordingIndex.withinQueryDeadline(now(), deadline)) return;
                source = monitor; currentAdapter = adapter; capturedRevision = revision;
            }
            // The local monitor is supplied by the hooked AudioService instance, never a Binder proxy.
            if (source == null) return;
            long capturedAt = now();
            stage = "读取录音状态列表";
            List<RecordingIndex.Row> rows = scheduler.snapshot(currentAdapter, source);
            Map<Integer, RecordingIndex.Owner> uidOwners = new HashMap<>();
            Map<Integer, List<SkippedRow>> skipped = new HashMap<>();
            List<Integer> queryUids = new ArrayList<>();
            synchronized (LOCK) {
                if (queryExpired || !RecordingIndex.withinQueryDeadline(now(), deadline)) return;
                if (!RecordingIndex.current(expected, generation, serial, querySerial,
                        capturedRevision, revision, running) || monitor != source) {
                    raced = true;
                    return;
                }
                Map<Integer, List<RecordingIndex.Row>> rowsByUid = new LinkedHashMap<>();
                for (RecordingIndex.Row row : rows) {
                    if (row.uid() >= 0)
                        rowsByUid.computeIfAbsent(row.uid(), ignored -> new ArrayList<>()).add(row);
                }
                int uniqueUids = 0;
                for (var group : rowsByUid.entrySet()) {
                    if (!RecordingIndex.withinQueryDeadline(now(), deadline)) return;
                    if (uniqueUids++ >= 256)
                        throw new IllegalStateException("Recording query owner capacity");
                    int uid = group.getKey();
                    boolean skip = skipOwnedQueries && !allUnknown && !UNKNOWN_UIDS.contains(uid);
                    List<SkippedRow> skippedRows = skip ? new ArrayList<>() : null;
                    if (skip) {
                        for (RecordingIndex.Row row : group.getValue()) {
                            RecordingIndex.Entry entry = index.get(row.identity());
                            if (!canSkipOwnerLocked(row, entry)) {
                                skip = false;
                                break;
                            }
                            skippedRows.add(new SkippedRow(row, entry, entry.owner));
                        }
                    }
                    if (skip) skipped.put(uid, skippedRows);
                    else queryUids.add(uid);
                }
            }
            // UID-only owner verification is done here, outside every platform/module lock.
            stage = "查询 UID 归属";
            for (int uid : queryUids) {
                if (!RecordingIndex.withinQueryDeadline(now(), deadline)) return;
                String[] packages = scheduler.getPackagesForUid(uid);
                RecordingIndex.Owner owner = null;
                if (packages != null && packages.length == 1) {
                    AppRecord record = AppService.peek(packages[0], uid / 100_000);
                    if (record != null && record.getUid() == uid)
                        owner = new RecordingIndex.Owner(uid, -1, record, record.getAppState(), null);
                }
                uidOwners.put(uid, owner);
            }
            stage = "合并并发布录音证据";
            synchronized (LOCK) {
                if (queryExpired || !RecordingIndex.withinQueryDeadline(now(), deadline)) return;
                if (!RecordingIndex.current(expected, generation, serial, querySerial,
                        capturedRevision, revision, running) || monitor != source) {
                    raced = true;
                    return;
                }
                for (List<SkippedRow> items : skipped.values()) {
                    for (SkippedRow item : items) {
                        if (!skipStillValidLocked(item)) {
                            raced = true;
                            return;
                        }
                    }
                }
                accepted = true;
                monitor = source;
                boolean unresolved = rows.stream().anyMatch(row -> row.uid() < 0
                        && index.get(row.identity()) == null);
                if (!unresolved) { UNKNOWN_UIDS.clear(); allUnknown = false; }
                Map<Integer, Long> effectiveCounts = new java.util.HashMap<>();
                for (RecordingIndex.Row row : rows) {
                    RecordingIndex.Entry entry = index.get(row.identity());
                    int uid = row.uid() >= 0 ? row.uid() : entry == null ? -1 : entry.uid;
                    effectiveCounts.merge(uid, 1L, Long::sum);
                }
                effectiveCounts.forEach((uid, count) -> {
                    if (uid >= 0 && count > RecordingIndex.UID_CAPACITY) unknownLocked(uid);
                });
                Set<Object> live = java.util.Collections.newSetFromMap(new IdentityHashMap<>());
                for (RecordingIndex.Row row : rows) {
                    live.add(row.identity());
                    RecordingIndex.Entry old = index.get(row.identity());
                    if (DEAD.contains(row.identity())) continue;
                    if (old != null && old.owner != null && !current(old.owner)) {
                        // An old platform record cannot migrate to a new AppState/UID owner.
                        DEAD.add(row.identity()); index.expire(row.identity()); continue;
                    }
                    if (allUnknown || UNKNOWN_UIDS.contains(old == null ? row.uid() : old.uid)) continue;
                    RecordingIndex.Owner owner = old == null ? null : old.owner;
                    if (!current(owner)) owner = uidOwners.get(row.uid());
                    if (owner != null && !current(owner)) owner = null;
                    if (old != null && row.uid() >= 0 && old.uid != row.uid()) {
                        index.remove(row.identity()); old = null;
                        owner = uidOwners.get(row.uid());
                    }
                    // A scan cannot reconstruct the PID of pre-install client registrations.
                    // Their trusted configuration may still supply unambiguous UID-only evidence.
                    if (!index.put(old == null ? row : withUid(row, old.uid), owner)) {
                        unknownLocked(row.uid());
                        continue;
                    }
                    index.configuration(old == null ? row : withUid(row, old.uid), owner, false, capturedAt);
                }
                for (RecordingIndex.Entry entry : index.snapshot())
                    if (!live.contains(entry.identity)) index.remove(entry.identity);
                DEAD.removeIf(identity -> !live.contains(identity));
                publishLocked();
            }
        } catch (Throwable error) {
            Diagnostics.warn("录音可信快照不可读，不恢复旧 recording 状态", "stage=" + stage, error);
        } finally {
            synchronized (LOCK) {
                if (running && generation == expected && querySerial == serial) {
                    boolean expired = queryExpired || !RecordingIndex.withinQueryDeadline(now(), deadline);
                    clearQueryLocked();
                    postLocked();
                    // The last tick may already have removed every published owner. Give the
                    // recovered worker one fresh budget, independently of one revision race.
                    if (!accepted && expired) {
                        if (!timeoutRetried) requestQueryLocked(true, raceRetried);
                    } else if (raced && !raceRetried) requestQueryLocked(timeoutRetried, true);
                }
            }
        }
    }

    private static void scheduleRecoveryLocked(AppRecord record, RecordingEvidenceSnapshot snapshot) {
        if (!RECOVERY.containsKey(record) && RECOVERY.size() >= 256) {
            warn("录音恢复队列已满"); return;
        }
        RECOVERY.put(record, snapshot);
        if (recoveryPosted) return;
        recoveryPosted = true;
        long expected = generation;
        if (!FreezerHandler.handler.post(() -> drainRecovery(expected))) {
            RECOVERY.clear(); recoveryPosted = false;
            warn("录音恢复投递失败");
        }
    }

    private static void drainRecovery(long expected) {
        IdentityHashMap<AppRecord, RecordingEvidenceSnapshot> requests;
        synchronized (LOCK) {
            if (!running || generation != expected) return;
            requests = new IdentityHashMap<>(RECOVERY); RECOVERY.clear(); recoveryPosted = false;
        }
        for (var request : requests.entrySet()) {
            AppRecord record = request.getKey();
            RecordingEvidenceSnapshot snapshot = request.getValue();
            try {
                synchronized (record) {
                    boolean live;
                    synchronized (LOCK) {
                        if (!running || generation != expected || snapshot.appState() != record.getAppState()
                                || AppService.peek(record.getPackageName(), record.getUserId()) != record) continue;
                        if (record.getRecordingEvidenceSnapshot() != snapshot) {
                            // A refresh may publish while this task waits for the AppRecord lock.
                            // Carry the latest evidence forward rather than losing the first thaw.
                            scheduleRecoveryLocked(record, record.getRecordingEvidenceSnapshot());
                            continue;
                        }
                        live = index.snapshot().stream().anyMatch(entry -> entry.owner != null
                                && entry.owner.record() == record && current(entry.owner)
                                && entry.deadline() > now());
                    }
                    if (live && isExempt(record)
                            && !AppConfigs.isBlackApp(record.getPackageName(), record.getUserId())) {
                        FreezerService.thaw(record, "录音使用");
                        FreezerHandler.sendTemporaryFreezeMessage(record, remainingMs(record), "录音复检");
                    } else {
                        FreezerHandler.sendFreezeMessage(record, "录音结束");
                    }
                }
            } catch (Throwable error) {
                Diagnostics.warn("录音异步恢复失败", record.getPackageName() + " user=" + record.getUserId(), error);
                if (record.getRecordingEvidenceSnapshot() == snapshot)
                    FreezerHandler.sendFreezeMessage(record, "录音恢复失败复检");
            }
        }
    }

    private static void warn(String message) {
        long time = now();
        if (time - lastWarning >= 5_000L) { lastWarning = time; Log.w(message); }
    }

    private static void unknownLocked(int uid) {
        if (UNKNOWN_UIDS.size() < RecordingIndex.CAPACITY) UNKNOWN_UIDS.add(uid);
        else allUnknown = true;
        warn("录音证据容量已满，受影响 UID 保留非续期 UNKNOWN");
        requestQueryLocked();
    }
}
