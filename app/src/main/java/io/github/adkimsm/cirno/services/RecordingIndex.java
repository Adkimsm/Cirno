package io.github.adkimsm.cirno.services;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;

/** Platform recording-state identity, not a UID-wide client-event counter. No Android I/O. */
public final class RecordingIndex {
    public static final int CAPACITY = 4096;
    public static final int UID_CAPACITY = 128;
    public static final long START_MS = 2_000L;
    public static final long UNKNOWN_MS = 5_000L;

    public record Owner(int uid, int pid, Object record, Object state, Object process) {}
    public record Row(Object identity, int riid, Object token, int uid, int port,
            boolean active, boolean silenced, boolean configured) {}

    public static final class Entry {
        public final Object identity;
        public final int riid;
        public final Object token;
        public final int uid;
        public final int port;
        public Owner owner;
        private long candidateAt = -1;
        private long trustedAt = -1;
        private boolean active;
        private boolean silenced;
        private boolean needsNative;

        private Entry(Row row, Owner owner) {
            identity = row.identity(); riid = row.riid(); token = row.token();
            uid = row.uid(); port = row.port(); this.owner = owner;
        }

        public long deadline() {
            if (silenced) return 0;
            if (active && !needsNative && trustedAt >= 0) return trustedAt + UNKNOWN_MS;
            return candidateAt < 0 ? 0 : candidateAt + START_MS;
        }

        public boolean trusted() { return active && !silenced && !needsNative && trustedAt >= 0; }
    }

    private final IdentityHashMap<Object, Entry> entries = new IdentityHashMap<>();

    public Entry get(Object identity) { return entries.get(identity); }
    public List<Entry> snapshot() { return new ArrayList<>(entries.values()); }
    public void remove(Object identity) { entries.remove(identity); }
    public int size() { return entries.size(); }

    public boolean put(Row row, Owner owner) {
        if (owner != null && owner.uid() != row.uid()) owner = null;
        Entry old = entries.get(row.identity());
        if (old != null) {
            if (owner != null && owner.uid() == old.uid) old.owner = owner;
            return true;
        }
        if (entries.size() >= CAPACITY || (row.uid() >= 0 && entries.values().stream()
                .filter(entry -> entry.uid == row.uid()).count() >= UID_CAPACITY)) return false;
        entries.put(row.identity(), new Entry(row, owner));
        return true;
    }

    /** Only an authenticated recorderEvent scope can grant a client START transition. */
    public void client(Object identity, Owner sender, int event, long time) {
        Entry entry = entries.get(identity);
        if (entry == null) return;
        // Even an unauthenticated START can modify the platform's cached active bit. It
        // must not become trusted on the next scan; only the real owner gets a grace.
        if (event == 0 && !entry.trusted()) entry.needsNative = true;
        if (!sameOwner(entry.owner, sender)) return;
        if (event == 0) {
            if (entry.candidateAt == -1 && !entry.trusted() && !entry.silenced)
                entry.candidateAt = time;
            if (!entry.trusted()) entry.needsNative = true;
            // A client START must not revive a cached configuration after STOP.
        } else if (event == 1) {
            entry.active = false;
            entry.needsNative = true;
            entry.candidateAt = -2; // Spent, not a fresh grace window on repeated START.
        }
    }

    /** A native configuration event, or a revision-fenced live platform scan. */
    public boolean configuration(Row row, Owner owner, boolean nativeEvent, long time) {
        if (!put(row, owner)) return false;
        Entry entry = entries.get(row.identity());
        entry.silenced = row.silenced();
        if (nativeEvent) entry.needsNative = false;
        entry.active = row.active() && row.configured();
        if ((!entry.active && (nativeEvent || row.configured() || entry.trustedAt >= 0))
                || entry.silenced) {
            entry.candidateAt = -2;
        } else if (entry.active && !entry.needsNative) {
            entry.trustedAt = time;
            entry.candidateAt = -2;
        }
        return true;
    }

    public static boolean requestMatches(RecordingRequestScope request, Object identity,
            int riid, long generation) {
        return request != null && request.generation == generation && request.riid == riid
                && request.identity == identity;
    }

    public void removeProcess(Object process) {
        if (process != null)
            entries.values().removeIf(entry -> entry.owner != null && entry.owner.process() == process);
    }

    public void expire(Object identity) {
        Entry entry = entries.get(identity);
        if (entry != null) {
            entry.active = false;
            entry.needsNative = true;
            entry.candidateAt = -2;
        }
    }

    public static boolean sameOwner(Owner first, Owner second) {
        return first != null && second != null && first.uid() == second.uid()
                && first.pid() > 0 && first.pid() == second.pid()
                && first.record() == second.record() && first.state() == second.state()
                && first.process() != null && first.process() == second.process();
    }

    public static boolean current(long expectedGeneration, long generation, long expectedSerial,
            long serial, long expectedRevision, long revision, boolean running) {
        return running && expectedGeneration == generation && expectedSerial == serial
                && expectedRevision == revision;
    }

    public static boolean withinQueryDeadline(long time, long deadline) {
        return time < deadline;
    }
}
