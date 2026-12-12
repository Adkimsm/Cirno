package nep.timeline.cirno.services;

import android.os.IBinder;
import android.os.SystemClock;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import nep.timeline.cirno.configs.checkers.AppConfigs;
import nep.timeline.cirno.entity.AppRecord;
import nep.timeline.cirno.entity.AppState;
import nep.timeline.cirno.entity.LocationEvidenceSnapshot;
import nep.timeline.cirno.log.Log;
import nep.timeline.cirno.log.Diagnostics;
import nep.timeline.cirno.reflect.CakeReflection;
import nep.timeline.cirno.threads.FreezerHandler;
import nep.timeline.cirno.threads.Handlers;
import nep.timeline.cirno.virtuals.ProcessRecord;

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
    private static boolean scanPosted;
    private static boolean scanUnavailable;
    private static long generation;
    private static long revision;
    private static long scanSerial;
    private static long lastWarning;
    private static Runnable expiry;
    private static Runnable scanTimeout;
    private static boolean scanRetried;
    private static boolean configurationChanged;

    private LocationEvidence() {}

    public static void start(int sdk) {
        synchronized (LOCK) {
            generation++;
            running = false; // Enabled only after all required observer handles are installed.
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
            posted = scanPosted = false;
            scanUnavailable = false;
            scanRetried = false;
            configurationChanged = false;
            if (expiry != null) Handlers.location.removeCallbacks(expiry);
            expiry = null;
            if (scanTimeout != null) Handlers.audio.removeCallbacks(scanTimeout);
            scanTimeout = null;
        }
        for (LocationListenerDeath death : deaths) death.close();
    }

    public static void onSystemReady() {
        synchronized (LOCK) {
            if (running) {
                scanRetried = false;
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
            if (!REVISIONS.containsKey(manager) && REVISIONS.size() >= MANAGER_CAPACITY) {
                index.markAllUnknown(now());
                requestScanLocked();
            } else {
                REVISIONS.put(manager, ++revision);
                if (removed != null) index.remove(removed);
                if (entry != null && !index.add(entry, now())) {
                    warn("定位证据容量已满，本 UID 降级为 UNKNOWN");
                    requestScanLocked();
                }
                if (failed) {
                    index.markAllUnknown(now());
                    requestScanLocked();
                }
            }
            postLocked();
        }
    }

    public static void onProcessRemoved(ProcessRecord process) {
        synchronized (LOCK) {
            if (!running) return;
            index.removeProcess(process);
            revision++;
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
        if (scanPosted || scanUnavailable) return;
        scanPosted = true;
        long expected = generation;
        long serial = ++scanSerial;
        // Watchdog runs elsewhere: a blocked location/platform query must not extend exemptions.
        scanTimeout = () -> {
            synchronized (LOCK) {
                if (!running || generation != expected || !scanPosted || serial != scanSerial) return;
                scanUnavailable = true;
                scanSerial++;
                index.markAllUnknown(now() - LocationRegistrationIndex.UNKNOWN_MS);
                limitPublishedLocked();
                warn("定位快照超时，停用本轮快照查询");
            }
        };
        if (!Handlers.audio.postDelayed(scanTimeout, LocationRegistrationIndex.UNKNOWN_MS)) {
            scanPosted = false;
            scanUnavailable = true;
            index.markAllUnknown(now());
            limitPublishedLocked();
            return;
        }
        if (!Handlers.location.post(() -> scan(expected, serial))) {
            scanPosted = false;
            Handlers.audio.removeCallbacks(scanTimeout);
            scanTimeout = null;
            index.markAllUnknown(now());
            limitPublishedLocked();
            warn("定位快照投递失败");
        }
    }

    private static void scan(long expected, long serial) {
        boolean complete = true;
        boolean raced = false;
        String stage = "初始化";
        try {
            LocationRegistrationAdapter current;
            Object lms;
            synchronized (LOCK) {
                if (!running || generation != expected || scanSerial != serial) return;
                current = adapter;
                lms = service;
            }
            if (lms == null) {
                stage = "获取 LocationManagerService";
                Class<?> manager = CakeReflection.findClass("android.os.ServiceManager", null);
                lms = CakeReflection.callStaticMethod(manager, "getService", "location");
                if (lms == null || !lms.getClass().getName().equals(LocationRegistrationAdapter.LMS))
                    throw new IllegalStateException("LocationManagerService is not local");
                synchronized (LOCK) {
                    if (generation != expected || !running) return;
                    service = lms;
                }
            }
            stage = "读取 provider managers";
            List<?> managers = current.managers(lms);
            if (managers.size() > MANAGER_CAPACITY)
                throw new IllegalStateException("Provider manager capacity");
            long before;
            synchronized (LOCK) { before = revision; }
            for (Object manager : managers) {
                stage = "读取 provider registration";
                long managerRevision;
                List<LocationRegistrationIndex.Entry> entries;
                synchronized (current.lock(manager)) {
                    synchronized (LOCK) {
                        if (!running || generation != expected || serial != scanSerial) return;
                        managerRevision = REVISIONS.getOrDefault(manager, 0L);
                    }
                    entries = current.snapshot(manager);
                }
                stage = "合并 provider registration";
                synchronized (LOCK) {
                    if (!running || generation != expected || serial != scanSerial) return;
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
                if (!running || generation != expected || serial != scanSerial) return;
                Set<Object> live = java.util.Collections.newSetFromMap(new IdentityHashMap<>());
                live.addAll(current.managers(lms));
                for (Object old : new ArrayList<>(REVISIONS.keySet())) {
                    if (!live.contains(old)) {
                        index.removeManager(old);
                        REVISIONS.remove(old);
                    }
                }
                if (complete && before == revision && live.size() == managers.size()
                        && live.containsAll(managers)) index.clearUnknown();
                else if (before != revision || live.size() != managers.size()
                        || !live.containsAll(managers)) raced = true;
                // A concurrently changed manager was already reconciled by its real events.
                // Keep existing uncertainty, but do not invent a failure for healthy events.
            }
        } catch (Throwable error) {
            synchronized (LOCK) {
                if (running && generation == expected) index.markAllUnknown(now());
            }
            Diagnostics.warn("定位存活快照失败，不恢复旧 location 状态", "stage=" + stage, error);
        } finally {
            synchronized (LOCK) {
                if (running && generation == expected) {
                    if (serial == scanSerial) {
                        scanPosted = false;
                        if (scanTimeout != null) Handlers.audio.removeCallbacks(scanTimeout);
                        scanTimeout = null;
                    }
                    postLocked();
                    if (raced && !scanRetried && !scanUnavailable) {
                        scanRetried = true;
                        requestScanLocked();
                    }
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
                        FreezerService.thaw(record);
                        if (snapshot.expiresAt() != Long.MAX_VALUE)
                            FreezerHandler.sendTemporaryFreezeMessage(record, remainingMs(record));
                    } else {
                        FreezerHandler.sendFreezeMessage(record);
                    }
                }
            } catch (Throwable error) {
                Diagnostics.warn("定位异步恢复失败", record.getPackageName() + " user=" + record.getUserId(), error);
                FreezerHandler.sendFreezeMessage(record);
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
            FreezerHandler.sendTemporaryFreezeMessage(record, Math.max(0, deadline - now()));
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
