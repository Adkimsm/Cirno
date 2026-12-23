package io.github.adkimsm.cirno.services;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;

/** Bounded evidence keyed by the actual service token, not package or record equality. */
final class ServiceExecutionIndex {
    static final int CAPACITY = 1024;
    static final long QUERY_MS = 1_500;
    private final IdentityHashMap<Object, Entry> entries = new IdentityHashMap<>();

    record Row(Object service, Object process, int pid, int uid, int nesting, long start,
            long timeout, boolean timeoutPending) {
        boolean executing() { return process != null && pid > 0 && nesting > 0; }

        long deadline() {
            // AOSP treats executingStart == now - timeout as not yet timed out.
            return !executing() || timeoutPending || start < 0 || timeout <= 0 ? 0
                    : start >= Long.MAX_VALUE - timeout ? Long.MAX_VALUE : start + timeout + 1;
        }

        long pendingUntil() {
            return executing() && timeoutPending && start >= 0 && start <= Long.MAX_VALUE - QUERY_MS
                    ? start + QUERY_MS : 0;
        }

        boolean from(int callerUid, int callerPid) {
            // Binder does not provide the caller PID for oneway transactions.
            return executing() && callerUid == uid && (callerPid == 0 || callerPid == pid);
        }

        boolean sameProcess(Row other) {
            return other != null && process == other.process && pid == other.pid && uid == other.uid;
        }
    }

    record Dispatch(long start, long timeout) {}

    record Entry(Row row, Object owner, Object state, long epoch, Dispatch dispatch) {
        boolean matches(Object current, Object currentState, long currentEpoch) {
            return owner == current && state == currentState && epoch == currentEpoch;
        }
    }

    static boolean newBump(Row before, Row after) {
        return after != null && after.executing() && after.sameProcess(before)
                && after.nesting() > Math.max(0, before.nesting());
    }

    Entry get(Object service) { return entries.get(service); }
    int size() { return entries.size(); }
    void clear() { entries.clear(); }
    void remove(Object service) { entries.remove(service); }

    static Entry observe(Entry previous, Row row, Object owner, Object state, long epoch, boolean bump) {
        boolean same = previous != null && previous.matches(owner, state, epoch)
                && row.sameProcess(previous.row);
        return new Entry(row, owner, state, epoch,
                !same || bump ? new Dispatch(row.start, row.timeout) : previous.dispatch);
    }

    boolean put(Entry entry) {
        Object service = entry.row.service;
        if (entries.size() >= CAPACITY && !entries.containsKey(service)) return false;
        entries.put(service, entry);
        return true;
    }

    List<Entry> forOwner(Object owner) {
        List<Entry> result = new ArrayList<>();
        for (Entry entry : entries.values()) if (entry.owner == owner) result.add(entry);
        return result;
    }

    List<Entry> forProcess(Object raw) {
        List<Entry> result = new ArrayList<>();
        for (Entry entry : entries.values()) if (entry.row.process == raw) result.add(entry);
        return result;
    }

    void removeOwner(Object owner) { entries.values().removeIf(entry -> entry.owner == owner); }
}
