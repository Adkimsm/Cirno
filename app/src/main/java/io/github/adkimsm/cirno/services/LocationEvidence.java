package io.github.adkimsm.cirno.services;

import android.os.IBinder;
import android.os.SystemClock;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import io.github.adkimsm.cirno.configs.checkers.AppConfigs;
import io.github.adkimsm.cirno.entity.AppRecord;
import io.github.adkimsm.cirno.entity.AppState;
import io.github.adkimsm.cirno.entity.LocationEvidenceSnapshot;
import io.github.adkimsm.cirno.log.Log;
import io.github.adkimsm.cirno.log.Diagnostics;
import io.github.adkimsm.cirno.reflect.CakeReflection;
import io.github.adkimsm.cirno.threads.FreezerHandler;
import io.github.adkimsm.cirno.threads.Handlers;
import io.github.adkimsm.cirno.virtuals.ProcessRecord;

/** Live continuous-listener evidence. Platform locks never enclose death linking or freezer I/O. */
public final class LocationEvidence {
    private static final Object LOCK = new Object();
    private static final int MANAGER_CAPACITY = 256;
    private static final IdentityHashMap<Object, Long> REVISIONS = new IdentityHashMap<>();
    private static final IdentityHashMap<IBinder, LocationListenerDeath> DEATHS = new IdentityHashMap<>();
    private static final IdentityHashMap<AppRecord, Boolean> PUBLISHED = new IdentityHashMap<>();
    private static final IdentityHashMap<AppRecord, LocationEvidenceSnapshot> RECOVERY = new IdentityHashMap<>();
    private static boolean recoveryPosted;
    private static LocationRegistrationIndex index = new LocationRegistrationIndex();
    private static LocationRegistrationAdapter adapter;
    private static Object service;
    private static boolean running;
    private static boolean posted;
    private static final ScanGate scanGate = new ScanGate();
    private static long generation;
    private static long revision;
    private static long scanSerial;
    private static long lastWarning;
    private static Runnable expiry;
    private static boolean configurationChanged;

    private LocationEvidence() {}

    public static void start(int sdk) {
        synchronized (LOCK) {
            generation++;
            running = false; // Enabled only after all required observer handles are installed.
            posted = false;
            scanSerial++;
            scanGate.cancelWatchdog();
            scanGate.requestReloadFollowUp();
            adapter = LocationRegistrationAdapter.supported(sdk)
                    ? new LocationRegistrationAdapter(sdk) : null;
        }
    }

    public static void ready() {
        synchronized (LOCK) { running = adapter != null; }
    }

    public static void stopForHotReload() {
        List<LocationListenerDeath> deaths;
        synchronized (LOCK) {
            running = false;
            generation++;
            scanSerial++;
            deaths = new ArrayList<>(DEATHS.values());
            DEATHS.clear();
            REVISIONS.clear();
            PUBLISHED.clear();
            RECOVERY.clear();
            recoveryPosted = false;
            index = new LocationRegistrationIndex();
            service = null;
            posted = false;
            configurationChanged = false;
            if (expiry != null) Handlers.location.removeCallbacks(expiry);
            expiry = null;
            scanGate.cancelWatchdog();
        }
        for (LocationListenerDeath death : deaths) death.close();
    }

    public static void onSystemReady() {
        synchronized (LOCK) {
            if (running) {
                // A process may attach after its provider was already read.
                revision++;
                requestScanLocked();
            }
        }
    }

    public static void onProcessAdded() {
        // An observer can see a real registration before the Cirno process cache attaches.
        onSystemReady();
    }

    /** Successful provider callbacks are the only event source, never the public LMS result. */
    public static void event(Object manager, Object removed, Object key, Object added) {
        LocationRegistrationAdapter current;
        long expectedGeneration;
        synchronized (LOCK) {
            if (!running) return;
            current = adapter;
            expectedGeneration = generation;
        }
        LocationRegistrationIndex.Entry entry = null;
        boolean failed = false;
        try {
            if (added != null) entry = current.capture(manager, key, added);
        } catch (Throwable error) {
            failed = true;
            Diagnostics.warn("定位 registration 证据不可读，等待可信快照", error);
        }
        synchronized (LOCK) {
            if (!running || generation != expectedGeneration) return;
            revision++;
            boolean rescan = removed != null && index.needsScanOnRemoval(removed);
            if (!REVISIONS.containsKey(manager) && REVISIONS.size() >= MANAGER_CAPACITY) {
                index.markAllUnknown(now());
            } else {
                REVISIONS.put(manager, revision);
                if (removed != null) index.remove(removed);
                if (entry != null && !index.add(entry, now())) {
                    warn("定位证据容量已满，本 UID 降级为 UNKNOWN");
                }
                if (failed) index.markAllUnknown(now());
            }
            if (rescan || index.isUnknown(entry == null ? -1 : entry.uid()))
                requestScanLocked();
            postLocked();
        }
    }

    public static void onProcessRemoved(ProcessRecord process) {
        synchronized (LOCK) {
            if (!running) return;
            index.removeProcess(process);
            revision++;
            int uid = process.getRunningUid();
            if (index.isUnknown(-1) || index.isUnknown(uid)) requestScanLocked();
            postLocked();
        }
    }

    public static void onConfigurationChanged() {
        synchronized (LOCK) {
            if (running) {
                configurationChanged = true;
                postLocked();
                requestScanLocked();
            }
        }
    }

    public static boolean isExempt(AppRecord record) {
        long time = now();
        synchronized (LOCK) {
            return running && record.getLocationEvidenceSnapshot().matches(record.getAppState(),
                    BackgroundStartRuntime.currentEpoch(), time)
                    && (!index.isUnknown(record.getUid())
                    || time < index.unknownDeadline(record.getUid()));
        }
    }

    public static long remainingMs(AppRecord record) {
        synchronized (LOCK) {
            return Math.max(1L, Math.min(record.getLocationEvidenceSnapshot().expiresAt(),
                    index.unknownDeadline(record.getUid())) - now());
        }
    }

    /** One worker owns the slot through exit; deadline expiry invalidates results, not ownership. */
    static final class ScanGate {
        interface Scheduler {
            boolean postWorker(Runnable task);
            boolean postWatchdog(Runnable task, long delayMs);
            void cancelWatchdog(Runnable task);
        }

        private final Scheduler scheduler;
        private long generation;
        private long serial;
        private long deadline;
        private boolean active;
        private boolean expired;
        private boolean followUp;
        private boolean retry;
        private boolean retryRaceUsed;
        private Runnable watchdog;

        ScanGate() { this(new Scheduler() {
            @Override public boolean postWorker(Runnable task) { return Handlers.location.post(task); }
            @Override public boolean postWatchdog(Runnable task, long delayMs) {
                return Handlers.audio.postDelayed(task, delayMs);
            }
            @Override public void cancelWatchdog(Runnable task) {
                Handlers.audio.removeCallbacks(task);
            }
        }); }

        ScanGate(Scheduler scheduler) { this.scheduler = scheduler; }

        boolean schedule(long expected, long token, long deadline, boolean retry,
                Runnable worker, Runnable onTimeout) {
            if (active) {
                requestFollowUp();
                return false;
            }
            this.retry = retry;
            if (!retry) retryRaceUsed = false;
            active = true;
            generation = expected;
            serial = token;
            this.deadline = deadline;
            expired = followUp = false;
            watchdog = onTimeout;
            if (scheduler.postWatchdog(watchdog, LocationRegistrationIndex.UNKNOWN_MS)
                    && scheduler.postWorker(worker)) return true;
            cancelWatchdog();
            reset();
            return false;
        }

        boolean owns(long expected, long token) {
            return active && generation == expected && serial == token;
        }

        boolean expire(long expected, long token) {
            if (!owns(expected, token) || expired) return false;
            expired = true;
            return true;
        }

        boolean valid(long expected, long token, long now) {
            if (!owns(expected, token)) return false;
            return !expired && now < deadline;
        }

        long unknownSince() { return deadline - LocationRegistrationIndex.UNKNOWN_MS; }

        void requestFollowUp() { if (active && !retry) followUp = true; }

        void requestReloadFollowUp() {
            if (active) {
                retryRaceUsed = false;
                followUp = true;
            }
        }

        boolean finish(long expected, long token, boolean complete, boolean raced) {
            if (!owns(expected, token)) return false;
            boolean again = followUp || (!retry && (expired || !complete || raced));
            // A retry can lose the last event during its read. Allow one fresh pass only.
            if (retry && !expired && raced && !retryRaceUsed) {
                retryRaceUsed = true;
                again = true;
            }
            cancelWatchdog();
            reset();
            return again;
        }

        void cancelWatchdog() {
            if (watchdog != null) scheduler.cancelWatchdog(watchdog);
            watchdog = null;
        }

        boolean active() { return active; }

        void reset() {
            active = expired = followUp = false;
            generation = serial = deadline = 0;
            watchdog = null;
        }

    }

    private static long now() { return SystemClock.elapsedRealtime(); }

    private static void postLocked() {
        if (posted) return;
        posted = true;
        long expected = generation;
        if (!Handlers.location.post(() -> {
            try {
                reconcile(expected);
            } catch (Throwable error) {
                synchronized (LOCK) {
                    if (running && generation == expected) {
                        posted = false;
                        index.markAllUnknown(now());
                        limitPublishedLocked();
                        Diagnostics.warn("定位证据合并失败，降级为 UNKNOWN", error);
                    }
                }
            }
        })) {
            posted = false;
            index.markAllUnknown(now());
            limitPublishedLocked();
            warn("定位证据任务投递失败");
        }
    }

    private static void requestScanLocked() {
        requestScanLocked(false);
    }

    private static void requestScanLocked(boolean retry) {
        if (scanGate.active()) {
            scanGate.requestFollowUp();
            return;
        }
        long expected = generation;
        long serial = ++scanSerial;
        boolean scheduled = scanGate.schedule(expected, serial,
                now() + LocationRegistrationIndex.UNKNOWN_MS, retry,
                () -> scan(expected, serial), () -> {
                    synchronized (LOCK) {
                        if (ownsScanLocked(expected, serial)) expireScanLocked();
                    }
                });
        if (!scheduled) {
            index.markAllUnknown(now());
            limitPublishedLocked();
            warn("定位快照投递失败");
            if (!retry) requestScanLocked(true);
        }
    }

    private static boolean ownsScanLocked(long expected, long serial) {
        return running && scanSerial == serial
                && scanGate.owns(expected, serial);
    }

    private static void expireScanLocked() {
        if (!ownsScanLocked(generation, scanSerial)
                || !scanGate.expire(generation, scanSerial)) return;
        index.markAllUnknown(scanGate.unknownSince());
        limitPublishedLocked();
        warn("定位快照超时，停用本轮快照查询");
    }

    private static boolean validScanLocked(long expected, long serial) {
        if (!ownsScanLocked(expected, serial)) return false;
        // The audio watchdog can itself be late. Queueing consumes the same budget as reading.
        boolean valid = scanGate.valid(expected, serial, now());
        if (!valid) expireScanLocked();
        return valid;
    }

    private static void scan(long expected, long serial) {
        boolean complete = true;
        boolean raced = false;
        long before = -1;
        String stage = "初始化";
        try {
            LocationRegistrationAdapter current;
            Object lms;
            synchronized (LOCK) {
                if (!validScanLocked(expected, serial)) return;
                current = adapter;
                lms = service;
                before = revision;
            }
            if (lms == null) {
                stage = "获取 LocationManagerService";
                Class<?> manager = CakeReflection.findClass("android.os.ServiceManager", null);
                lms = CakeReflection.callStaticMethod(manager, "getService", "location");
                if (lms == null) {
                    complete = false;
                    synchronized (LOCK) {
                        if (validScanLocked(expected, serial)) index.markAllUnknown(now());
                    }
                    return;
                }
                if (!isLocalLocationManagerService(lms))
                    throw new IllegalStateException(
                            "LocationManagerService is not local: " + lms.getClass().getName());
                synchronized (LOCK) {
                    if (!validScanLocked(expected, serial)) return;
                    service = lms;
                }
            }
            stage = "读取 provider managers";
            List<?> managers = current.managers(lms);
            if (managers.size() > MANAGER_CAPACITY)
                throw new IllegalStateException("Provider manager capacity");
            for (Object manager : managers) {
                stage = "读取 provider registration";
                long managerRevision;
                List<LocationRegistrationIndex.Entry> entries;
                synchronized (current.lock(manager)) {
                    synchronized (LOCK) {
                        if (!validScanLocked(expected, serial)) return;
                        managerRevision = REVISIONS.getOrDefault(manager, 0L);
                    }
                    entries = current.snapshot(manager);
                }
                stage = "合并 provider registration";
                synchronized (LOCK) {
                    if (!validScanLocked(expected, serial)) return;
                    if (!canApplySnapshot(expected, generation, serial, scanSerial,
                            managerRevision, REVISIONS.getOrDefault(manager, 0L), running)) {
                        complete = false;
                        raced = true;
                        continue; // A newer event owns this manager, never overwrite it.
                    }
                    index.removeManager(manager);
                    for (LocationRegistrationIndex.Entry entry : entries)
                        if (!index.add(entry, now())) complete = false;
                    REVISIONS.put(manager, managerRevision);
                }
            }
            stage = "复核存活 provider managers";
            synchronized (LOCK) {
                if (!validScanLocked(expected, serial)) return;
                Set<Object> live = java.util.Collections.newSetFromMap(new IdentityHashMap<>());
                live.addAll(current.managers(lms));
                for (Object old : new ArrayList<>(REVISIONS.keySet())) {
                    if (!live.contains(old)) {
                        index.removeManager(old);
                        REVISIONS.remove(old);
                    }
                }
                if (live.size() != managers.size() || !live.containsAll(managers)) raced = true;
                // A concurrently changed manager was already reconciled by its real events.
                // Keep existing uncertainty, but do not invent a failure for healthy events.
            }
        } catch (Throwable error) {
            complete = false;
            synchronized (LOCK) {
                if (validScanLocked(expected, serial)) index.markAllUnknown(now());
            }
            Diagnostics.warn("定位存活快照失败，不恢复旧 location 状态", "stage=" + stage, error);
        } finally {
            synchronized (LOCK) {
                if (scanGate.owns(expected, serial)) {
                    boolean current = running && generation == expected;
                    boolean valid = current && validScanLocked(expected, serial);
                    raced |= before != revision;
                    if (valid && complete && !raced) index.clearUnknown();
                    boolean followUp = scanGate.finish(expected, serial, complete, valid && raced);
                    if (current) postLocked();
                    if (running && followUp) requestScanLocked(true);
                }
            }
        }
    }

    private static void reconcile(long expected) {
        List<LocationRegistrationIndex.Entry> entries;
        synchronized (LOCK) {
            if (!running || generation != expected) return;
            posted = false;
            entries = index.snapshot();
        }
        // Link every distinct Binder, including the second listener and multiple providers.
        for (LocationRegistrationIndex.Entry entry : entries) {
            IBinder binder = (IBinder) entry.binder();
            LocationListenerDeath death;
            synchronized (LOCK) {
                if (!running || generation != expected) return;
                if (DEATHS.containsKey(binder)) continue;
                death = new LocationListenerDeath(binder, recipient -> {
                    synchronized (LOCK) {
                        if (running && generation == expected && DEATHS.get(binder) == recipient) {
                            index.removeBinder(binder);
                            revision++;
                            postLocked();
                        }
                    }
                });
                DEATHS.put(binder, death);
            }
            death.link();
            boolean stale;
            synchronized (LOCK) {
                stale = !running || generation != expected || DEATHS.get(binder) != death;
            }
            if (stale) { death.close(); return; }
        }
        List<LocationListenerDeath> unlink = new ArrayList<>();
        synchronized (LOCK) {
            if (!running || generation != expected) return;
            long time = now();
            boolean refreshRecovery = configurationChanged;
            configurationChanged = false;
            IdentityHashMap<AppRecord, Set<IBinder>> listeners = new IdentityHashMap<>();
            IdentityHashMap<AppRecord, Long> deadlines = new IdentityHashMap<>();
            Set<IBinder> used = java.util.Collections.newSetFromMap(new IdentityHashMap<>());
            long nextRegistrationExpiry = Long.MAX_VALUE;
            for (LocationRegistrationIndex.Entry entry : index.snapshot()) {
                AppRecord record = (AppRecord) entry.record();
                ProcessRecord process = (ProcessRecord) entry.process();
                LocationListenerDeath death = DEATHS.get(entry.binder());
                if (death == null && current(entry, record, process) && entry.expiresAt() > time) {
                    // An event can arrive while another Binder is linking outside LOCK. Keep
                    // the new row for the already coalesced next pass; it is not live yet.
                    postLocked();
                    continue;
                }
                if (!current(entry, record, process) || entry.expiresAt() <= time
                        || death == null || !death.alive()) {
                    index.remove(entry.registration());
                    continue;
                }
                used.add((IBinder) entry.binder());
                nextRegistrationExpiry = Math.min(nextRegistrationExpiry, entry.expiresAt());
                listeners.computeIfAbsent(record, ignored -> new HashSet<>())
                        .add((IBinder) entry.binder());
                deadlines.merge(record, entry.expiresAt(), Math::max);
            }
            for (IBinder binder : new ArrayList<>(DEATHS.keySet())) {
                if (!used.contains(binder)) {
                    unlink.add(DEATHS.remove(binder));
                }
            }
            IdentityHashMap<AppRecord, Boolean> records = new IdentityHashMap<>(PUBLISHED);
            for (AppRecord record : listeners.keySet()) records.put(record, true);
            long next = nextRegistrationExpiry;
            for (AppRecord record : records.keySet()) {
                if (AppService.peek(record.getPackageName(), record.getUserId()) != record) {
                    PUBLISHED.remove(record);
                    continue;
                }
                AppState state = record.getAppState();
                LocationEvidenceSnapshot old = record.getLocationEvidenceSnapshot();
                Set<IBinder> binders = listeners.getOrDefault(record, Set.of());
                boolean active = !binders.isEmpty();
                long deadline = deadlines.getOrDefault(record, 0L);
                deadline = exemptionDeadline(old, state, BackgroundStartRuntime.currentEpoch(),
                        active ? deadline : 0, index.isUnknown(record.getUid()),
                        index.unknownDeadline(record.getUid()), time);
                active = deadline > time;
                boolean changed = old.appState() != state || old.active() != active
                        || old.expiresAt() != deadline
                        || old.epoch() != BackgroundStartRuntime.currentEpoch();
                LocationEvidenceSnapshot snapshot = changed ? new LocationEvidenceSnapshot(state,
                        BackgroundStartRuntime.currentEpoch(), ++revision, active, deadline) : old;
                record.setLocationEvidenceSnapshot(snapshot);
                state.replaceLocationSnapshot(binders, active);
                if (active) next = Math.min(next, deadline);
                if (!active && binders.isEmpty()) PUBLISHED.remove(record);
                else PUBLISHED.put(record, true);
                if (changed || (refreshRecovery && active) || RECOVERY.containsKey(record))
                    scheduleRecovery(record, snapshot, expected);
            }
            if (expiry != null) Handlers.location.removeCallbacks(expiry);
            expiry = null;
            if (next != Long.MAX_VALUE) {
                expiry = () -> {
                    synchronized (LOCK) {
                        if (running && generation == expected) postLocked();
                    }
                };
                Handlers.location.postDelayed(expiry, Math.max(1, next - time));
            }
        }
        for (LocationListenerDeath death : unlink) death.close();
    }

    private static boolean current(LocationRegistrationIndex.Entry entry, AppRecord record,
            ProcessRecord process) {
        return AppService.peek(entry.packageName(), entry.userId()) == record
                && record.getAppState() == entry.state() && record.getUid() == entry.uid()
                && process.getPid() == entry.pid() && process.getRunningUid() == entry.uid()
                && record.getProcessRecords().stream().anyMatch(candidate -> candidate == process);
    }

    static boolean isLocalLocationManagerService(Object service) {
        if (service == null) return false;
        for (Class<?> type = service.getClass(); type != null; type = type.getSuperclass()) {
            if (LocationRegistrationAdapter.LMS.equals(type.getName())) return true;
        }
        return false;
    }

    static long exemptionDeadline(LocationEvidenceSnapshot old, AppState state, long epoch,
            long trustedDeadline, boolean unknown, long unknownDeadline, long time) {
        long deadline = trustedDeadline;
        if (unknown) {
            // Uncertainty can only retain evidence already trusted by this runtime instance.
            deadline = old.appState() == state && old.epoch() == epoch && old.active()
                    ? Math.min(old.expiresAt(), unknownDeadline) : 0;
        }
        return deadline > time ? deadline : 0;
    }

    static boolean canApplySnapshot(long expectedGeneration, long currentGeneration,
            long expectedSerial, long currentSerial, long capturedRevision,
            long currentRevision, boolean active) {
        return active && expectedGeneration == currentGeneration
                && expectedSerial == currentSerial && capturedRevision == currentRevision;
    }

    private static boolean hasLiveOwnerLocked(AppRecord record) {
        for (LocationRegistrationIndex.Entry entry : index.snapshot()) {
            if (entry.record() != record || entry.expiresAt() <= now()) continue;
            LocationListenerDeath death = DEATHS.get(entry.binder());
            if (death != null && death.alive()
                    && current(entry, record, (ProcessRecord) entry.process())) return true;
        }
        return false;
    }

    private static void scheduleRecovery(AppRecord record, LocationEvidenceSnapshot snapshot,
            long expected) {
        if (!RECOVERY.containsKey(record) && RECOVERY.size() >= 256) {
            warn("定位恢复队列已满");
            return;
        }
        RECOVERY.put(record, snapshot);
        if (recoveryPosted) return;
        recoveryPosted = true;
        if (!FreezerHandler.handler.post(() -> drainRecovery(expected))) {
            recoveryPosted = false;
            RECOVERY.clear();
            warn("定位恢复投递失败");
        }
    }

    private static void drainRecovery(long expected) {
        IdentityHashMap<AppRecord, LocationEvidenceSnapshot> requests;
        synchronized (LOCK) {
            if (!running || generation != expected) return;
            requests = new IdentityHashMap<>(RECOVERY);
            RECOVERY.clear();
            recoveryPosted = false;
        }
        for (Map.Entry<AppRecord, LocationEvidenceSnapshot> request : requests.entrySet()) {
            AppRecord record = request.getKey();
            LocationEvidenceSnapshot snapshot = request.getValue();
            try {
                synchronized (record) {
                    synchronized (LOCK) {
                        if (!running || generation != expected
                                || record.getLocationEvidenceSnapshot() != snapshot
                                || record.getAppState() != snapshot.appState()
                                || AppService.peek(record.getPackageName(), record.getUserId()) != record)
                            continue;
                        if (snapshot.active() && !hasLiveOwnerLocked(record)) continue;
                    }
                    boolean allowed = AppConfigs.isLocationUseAllowed(record.getPackageName(), record.getUserId())
                            && !AppConfigs.isBlackApp(record.getPackageName(), record.getUserId());
                    if (allowed && isExempt(record)) {
                        FreezerHandler.sendLocationFreezeMessage(record,
                                snapshot.expiresAt() == Long.MAX_VALUE ? Long.MAX_VALUE : remainingMs(record),
                                "定位复检");
                        FreezerService.thawProcesses(record, "定位使用");
                    } else {
                        FreezerHandler.sendLocationEndedFreezeMessage(record, "定位结束");
                    }
                }
            } catch (Throwable error) {
                Diagnostics.warn("定位异步恢复失败", record.getPackageName() + " user=" + record.getUserId(), error);
                FreezerHandler.sendFreezeMessage(record, "定位恢复失败复检");
            }
        }
    }

    private static void limitPublishedLocked() {
        for (AppRecord record : PUBLISHED.keySet()) {
            if (!index.isUnknown(record.getUid())) continue;
            LocationEvidenceSnapshot old = record.getLocationEvidenceSnapshot();
            long deadline = Math.min(old.expiresAt(), index.unknownDeadline(record.getUid()));
            if (deadline >= old.expiresAt()) continue;
            record.setLocationEvidenceSnapshot(new LocationEvidenceSnapshot(old.appState(),
                    old.epoch(), ++revision, old.active(), deadline));
            // A previously trusted exemption must end even if the query handler is blocked.
            FreezerHandler.sendLocationFreezeMessage(record, Math.max(0, deadline - now()), "定位复检");
        }
    }

    private static void warn(String message) {
        warn(message, null);
    }

    private static void warn(String message, Throwable error) {
        long time = now();
        if (time - lastWarning >= 5_000L) {
            lastWarning = time;
            if (error == null) Log.w(message);
            else Log.w(message, error);
        }
    }

}
