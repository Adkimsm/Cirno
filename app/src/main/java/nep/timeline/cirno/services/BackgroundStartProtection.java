package nep.timeline.cirno.services;

import android.os.SystemClock;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;

import nep.timeline.cirno.entity.AppRecord;
import nep.timeline.cirno.entity.AppState;

/** Bounded, epoch-scoped protection from premature refreezing; it is not authorization. */
public final class BackgroundStartProtection {
    public enum Kind {
        ACTIVITY(10_000L),
        SERVICE(3_000L),
        MEDIA(3_000L);

        private final long durationMs;

        Kind(long durationMs) {
            this.durationMs = durationMs;
        }
    }

    private static final int CAPACITY = 256;
    private static final Object LOCK = new Object();
    private static final Map<Key, Entry> ENTRIES = new HashMap<>();

    private BackgroundStartProtection() {
    }

    /** Returns false when the bounded table cannot safely accept another protection. */
    public static boolean protect(String packageName, int userId, AppRecord record,
            AppState appState, long epoch, Kind kind) {
        return acquire(packageName, userId, record, appState, epoch, kind) != null;
    }

    /** A caller can cancel only its own lease, never a newer operation's protection. */
    public static Lease acquire(String packageName, int userId, AppRecord record,
            AppState appState, long epoch, Kind kind) {
        return acquireAt(packageName, userId, record, appState, epoch, kind,
                SystemClock.elapsedRealtime());
    }

    public static Lease acquireForUid(String packageName, int userId, int uid, AppRecord record,
            AppState appState, long epoch, Kind kind) {
        if (uid < 0 || (record != null && record.getUid() != uid)) return null;
        return acquireAt(packageName, userId, uid, record, appState, epoch, kind, SystemClock.elapsedRealtime());
    }

    static Lease acquireAt(String packageName, int userId, AppRecord record,
            AppState appState, long epoch, Kind kind, long now) {
        return acquireAt(packageName, userId, record == null ? -1 : record.getUid(), record, appState, epoch, kind, now);
    }

    private static Lease acquireAt(String packageName, int userId, int expectedUid, AppRecord record,
            AppState appState, long epoch, Kind kind, long now) {
        if (packageName == null || kind == null || epoch != BackgroundStartRuntime.currentEpoch())
            return null;

        if (record != null && appState != record.getAppState())
            return null;
        synchronized (LOCK) {
            if (epoch != BackgroundStartRuntime.currentEpoch()
                    || (record != null && appState != record.getAppState()))
                return null;
            pruneExpired(now, epoch);
            Key key = new Key(packageName, userId, kind);
            if (!ENTRIES.containsKey(key) && ENTRIES.size() >= CAPACITY)
                return null;
            Entry entry = new Entry(record, appState, expectedUid, epoch, now + kind.durationMs);
            ENTRIES.put(key, entry);
            return new Lease(key, entry);
        }
    }

    public static void cancel(Lease lease) {
        if (lease == null)
            return;
        synchronized (LOCK) {
            ENTRIES.remove(lease.key, lease.entry);
        }
    }

    public static boolean isCurrent(Lease lease) {
        if (lease == null) return false;
        synchronized (LOCK) {
            return ENTRIES.get(lease.key) == lease.entry && lease.entry.epoch == BackgroundStartRuntime.currentEpoch()
                    && SystemClock.elapsedRealtime() < lease.entry.expiresAt;
        }
    }

    public static final class Lease {
        private final Key key;
        private final Entry entry;

        private Lease(Key key, Entry entry) {
            this.key = key;
            this.entry = entry;
        }

        public long expiresAt() {
            return entry.expiresAt;
        }
    }

    public static boolean isProtected(String packageName, int userId,
            AppRecord currentRecord, AppState currentAppState, long epoch) {
        if (packageName == null)
            return false;
        synchronized (LOCK) {
            long now = SystemClock.elapsedRealtime();
            pruneExpired(now, epoch);
            for (Kind kind : Kind.values()) {
                Entry entry = ENTRIES.get(new Key(packageName, userId, kind));
                if (entry != null && entry.matches(currentRecord, currentAppState, epoch, now))
                    return true;
            }
            return false;
        }
    }

    /** Binds a cold-start protection when ProcessService observes a live matching process. */
    public static void attach(String packageName, int userId, AppRecord record) {
        if (packageName == null || record == null || !packageName.equals(record.getPackageName())
                || userId != record.getUserId())
            return;
        synchronized (LOCK) {
            long now = SystemClock.elapsedRealtime();
            long epoch = BackgroundStartRuntime.currentEpoch();
            pruneExpired(now, epoch);
            for (Kind kind : Kind.values()) {
                Entry entry = ENTRIES.get(new Key(packageName, userId, kind));
                if (entry != null && entry.record == null && (entry.expectedUid < 0 || entry.expectedUid == record.getUid())) {
                    entry.record = record;
                    entry.appState = record.getAppState();
                }
            }
        }
    }

    public static void clear() {
        synchronized (LOCK) {
            ENTRIES.clear();
        }
    }

    public static long remainingMs(String packageName, int userId, AppRecord record,
            AppState appState, long epoch) {
        synchronized (LOCK) {
            long now = SystemClock.elapsedRealtime();
            pruneExpired(now, epoch);
            long remaining = 0;
            for (Kind kind : Kind.values()) {
                Entry entry = ENTRIES.get(new Key(packageName, userId, kind));
                if (entry != null && entry.matches(record, appState, epoch, now))
                    remaining = Math.max(remaining, entry.expiresAt - now);
            }
            return remaining;
        }
    }

    private static void pruneExpired(long now, long epoch) {
        Iterator<Map.Entry<Key, Entry>> iterator = ENTRIES.entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<Key, Entry> current = iterator.next();
            Entry entry = current.getValue();
            if (entry.epoch != epoch || now >= entry.expiresAt)
                iterator.remove();
        }
    }

    private record Key(String packageName, int userId, Kind kind) {
    }

    private static final class Entry {
        private AppRecord record;
        private AppState appState;
        private final int expectedUid;
        private final long epoch;
        private final long expiresAt;

        private Entry(AppRecord record, AppState appState, int expectedUid, long epoch, long expiresAt) {
            this.record = record;
            this.appState = appState;
            this.expectedUid = expectedUid;
            this.epoch = epoch;
            this.expiresAt = expiresAt;
        }

        private boolean matches(AppRecord candidateRecord, AppState candidateState,
                long candidateEpoch, long now) {
            return epoch == candidateEpoch && now < expiresAt && record == candidateRecord
                    && appState == candidateState
                    && (record == null || record.getAppState() == appState);
        }
    }
}
