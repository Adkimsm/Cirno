package nep.timeline.cirno.binder;

import java.util.IdentityHashMap;
import java.util.List;
import java.util.function.BooleanSupplier;

/** A bounded table of prepared, single-dispatch operations. All transitions use token identity. */
final class InteractionOperations {
    static final int GLOBAL_CAPACITY = 256;
    static final int HOST_CAPACITY = 32;
    static final int MAX_STEPS = 32;
    static final long CLAIM_WINDOW_MS = 5_000;

    record Target(String packageName, String className, int uid, int userId, long version) {}

    private final IdentityHashMap<Object, Prepared> entries = new IdentityHashMap<>();
    private final IdentityHashMap<Prepared, Boolean> claimed = new IdentityHashMap<>();

    record Prepared(Object token, InteractionSessions.Session session, Object source,
                    Object revision, List<Target> targets, BooleanSupplier current, Runnable cancel, long expiresAt) {}

    synchronized Prepared publish(Object token, InteractionSessions.Session session, Object source,
            Object revision, List<Target> targets, BooleanSupplier current, Runnable cancel, long now) {
        prune(now);
        if (token == null || session == null || source == null || revision == null || current == null
                || cancel == null || targets.isEmpty()
                || targets.size() > MAX_STEPS || entries.containsKey(token)
                || entries.size() + claimed.size() >= GLOBAL_CAPACITY) return null;
        int count = 0;
        for (Prepared item : entries.values()) {
            if (item.session().host().matches(session.host()) && ++count >= HOST_CAPACITY) return null;
        }
        for (Prepared item : claimed.keySet()) {
            if (item.session().host().matches(session.host()) && ++count >= HOST_CAPACITY) return null;
        }
        Prepared item = new Prepared(token, session, source, revision, List.copyOf(targets), current, cancel, now + CLAIM_WINDOW_MS);
        entries.put(token, item);
        return item;
    }

    synchronized Prepared candidate(Object token, InteractionSessions.Host caller, Object source, long now) {
        prune(now);
        Prepared item = entries.get(token);
        return item != null && item.source() == source && item.session().host().matches(caller) ? item : null;
    }

    synchronized boolean hasTransport(Object token, Object source, int uid, int pid, long now) {
        Prepared item = entries.get(token);
        if (item == null || item.source() != source || now >= item.expiresAt()) return false;
        var host = item.session().host();
        return host.uid() == uid && host.pid() == pid;
    }

    synchronized Claim claim(Prepared expected, long now) {
        prune(now);
        if (expected == null || entries.get(expected.token()) != expected || !expected.current().getAsBoolean()) return null;
        entries.remove(expected.token());
        claimed.put(expected, Boolean.TRUE);
        return new Claim(this, expected);
    }

    synchronized void cancel(Object token, InteractionSessions.Session session) {
        Prepared item = entries.get(token);
        if (item != null && item.session() == session) {
            entries.remove(token);
            item.cancel().run();
        }
    }

    synchronized void invalidate(InteractionSessions.Session session) {
        entries.values().removeIf(item -> item.session() == session && cancel(item));
        claimed.keySet().removeIf(item -> item.session() == session && cancel(item));
    }

    synchronized void clear() {
        entries.values().removeIf(InteractionOperations::cancel);
        claimed.keySet().removeIf(InteractionOperations::cancel);
    }

    synchronized void expire(long now) { prune(now); }

    private void prune(long now) {
        entries.values().removeIf(item -> now >= item.expiresAt() && cancel(item));
        claimed.keySet().removeIf(item -> now >= item.expiresAt() && cancel(item));
    }

    private synchronized void finish(Prepared item, boolean success) {
        if (claimed.remove(item) != null && !success) item.cancel().run();
    }

    private static boolean cancel(Prepared item) {
        item.cancel().run();
        return true;
    }

    static final class Claim {
        private final InteractionOperations operations;
        private final Prepared prepared;
        private int next;
        private int delivered;
        private boolean failed;
        private boolean broadcast;
        private final java.util.BitSet broadcastSteps = new java.util.BitSet(MAX_STEPS);

        private Claim(InteractionOperations operations, Prepared prepared) {
            this.operations = operations;
            this.prepared = prepared;
        }

        Prepared prepared() { return prepared; }

        int nextIndex() {
            synchronized (operations) { return next; }
        }

        void reject() {
            synchronized (operations) { failed = true; }
        }

        boolean take(Target actual, long now) {
            synchronized (operations) {
                if (broadcast || !isCurrentLocked(now) || next != delivered || next >= prepared.targets().size()) return false;
                if (!prepared.targets().get(next).equals(actual)) {
                    failed = true;
                    return false;
                }
                next++;
                return true;
            }
        }

        boolean matchesTaken(Target actual, long now) {
            synchronized (operations) {
                return isCurrentLocked(now) && next == delivered + 1 && prepared.targets().get(next - 1).equals(actual);
            }
        }

        boolean canTake(long now) {
            synchronized (operations) {
                return isCurrentLocked(now) && next == delivered && next < prepared.targets().size();
            }
        }

        boolean delivered(Target actual, long now) {
            synchronized (operations) {
                if (!matchesTaken(actual, now)) {
                    failed = true;
                    return false;
                }
                delivered++;
                return true;
            }
        }

        /** Broadcast resolution can split and reorder receivers, but cannot add or replay one. */
        boolean enqueueBroadcast(int index, Target actual, long now) {
            synchronized (operations) {
                if (next != 0 || delivered != 0 || !isCurrentLocked(now) || index < 0 || index >= prepared.targets().size()
                        || !prepared.targets().get(index).equals(actual) || broadcastSteps.get(index)) return false;
                broadcast = true;
                broadcastSteps.set(index);
                return true;
            }
        }

        boolean canEnqueueBroadcast(int index, long now) {
            synchronized (operations) {
                return next == 0 && delivered == 0 && isCurrentLocked(now) && index >= 0
                        && index < prepared.targets().size() && !broadcastSteps.get(index);
            }
        }

        void finishBroadcast(boolean success) {
            synchronized (operations) {
                // Platform permission/visibility filtering can legitimately remove candidates.
                // Only actually queued receivers retain a queue observation, never a new grant.
                operations.finish(prepared, success && !failed && broadcast && !broadcastSteps.isEmpty());
            }
        }

        private boolean isCurrentLocked(long now) {
            return !failed && now < prepared.expiresAt() && operations.claimed.containsKey(prepared)
                    && prepared.current().getAsBoolean();
        }

        void finish(boolean success) {
            synchronized (operations) {
                operations.finish(prepared, success && !failed && !broadcast && delivered == prepared.targets().size());
            }
        }
    }
}
