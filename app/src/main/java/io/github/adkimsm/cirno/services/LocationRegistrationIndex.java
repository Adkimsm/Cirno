package io.github.adkimsm.cirno.services;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/** Identity-based bookkeeping only. Callers serialize access; no Android services or I/O. */
public final class LocationRegistrationIndex {
    public static final int CAPACITY = 4096;
    public static final int UID_CAPACITY = 128;
    public static final long UNKNOWN_MS = 1_500L;
    private final IdentityHashMap<Object, Entry> entries = new IdentityHashMap<>();
    private final Map<Integer, Integer> counts = new HashMap<>();
    private final Map<Integer, Long> unknown = new HashMap<>();
    private long globalUnknown = Long.MAX_VALUE;

    public record Entry(Object manager, Object registration, Object binder, String provider,
            String packageName, int uid, int pid, int userId, long expiresAt,
            Object record, Object state, Object process) {}

    public boolean add(Entry entry, long now) {
        remove(entry.registration());
        if (entry.expiresAt() <= now)
            return true;
        if (entries.size() >= CAPACITY || counts.getOrDefault(entry.uid(), 0) >= UID_CAPACITY) {
            markUnknown(entry.uid(), now);
            return false;
        }
        entries.put(entry.registration(), entry);
        counts.merge(entry.uid(), 1, Integer::sum);
        return true;
    }

    public void remove(Object registration) {
        Entry previous = entries.remove(registration);
        if (previous != null) {
            int count = counts.get(previous.uid()) - 1;
            if (count == 0) counts.remove(previous.uid());
            else counts.put(previous.uid(), count);
        }
    }

    /** Check before removal: a capacity-rejected registration has no indexed UID. */
    boolean needsScanOnRemoval(Object registration) {
        if (globalUnknown != Long.MAX_VALUE) return true;
        if (unknown.isEmpty()) return false;
        Entry entry = entries.get(registration);
        return entry == null || unknown.containsKey(entry.uid()) || entries.size() == CAPACITY;
    }

    public void removeBinder(Object binder) {
        for (Entry entry : snapshot())
            if (entry.binder() == binder) remove(entry.registration());
    }

    public void removeManager(Object manager) {
        for (Entry entry : snapshot())
            if (entry.manager() == manager) remove(entry.registration());
    }

    public void removeProcess(Object process) {
        for (Entry entry : snapshot())
            if (entry.process() == process) remove(entry.registration());
    }

    public void markUnknown(int uid, long now) {
        if (unknown.containsKey(uid)) return;
        if (unknown.size() < 256) unknown.put(uid, now + UNKNOWN_MS);
        else markAllUnknown(now);
    }

    public void markAllUnknown(long now) {
        globalUnknown = Math.min(globalUnknown, now + UNKNOWN_MS);
    }

    /** Only a complete, revision-checked system scan may clear missing-evidence uncertainty. */
    public void clearUnknown() {
        unknown.clear();
        globalUnknown = Long.MAX_VALUE;
    }

    public boolean isUnknown(int uid) {
        return globalUnknown != Long.MAX_VALUE || unknown.containsKey(uid);
    }

    public long unknownDeadline(int uid) {
        return Math.min(globalUnknown, unknown.getOrDefault(uid, Long.MAX_VALUE));
    }

    public int size() { return entries.size(); }
    public List<Entry> snapshot() { return new ArrayList<>(entries.values()); }
}
