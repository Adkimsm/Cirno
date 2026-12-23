package io.github.adkimsm.cirno.binder;

import java.util.IdentityHashMap;

/** Per-attempt results; neither registration nor a failed platform bind grants permission. */
final class TileBindAttempts {
    static final int GLOBAL_CAPACITY = 256;
    static final int SESSION_CAPACITY = 32;
    static final long TTL_MS = 5_000;

    static final class Attempt {
        final Object token;
        final InteractionSessions.Session session;
        final Object manager;
        final InteractionOperations.Target target;
        final long expiresAt;
        private boolean claimed;
        private int result = InteractionProtocol.ATTEMPT_UNKNOWN;
        private boolean finished;

        Attempt(Object token, InteractionSessions.Session session, Object manager, InteractionOperations.Target target, long now) {
            this.token = token;
            this.session = session;
            this.manager = manager;
            this.target = target;
            expiresAt = now + TTL_MS;
        }
    }

    private final IdentityHashMap<Object, Attempt> entries = new IdentityHashMap<>();

    synchronized Attempt publish(Object token, InteractionSessions.Session session,
            Object manager, InteractionOperations.Target target, long now) {
        expire(now);
        if (token == null || session == null || manager == null || target == null || entries.containsKey(token)
                || entries.size() >= GLOBAL_CAPACITY) return null;
        int count = 0;
        for (var item : entries.values()) if (item.session == session && ++count >= SESSION_CAPACITY) return null;
        var attempt = new Attempt(token, session, manager, target, now);
        entries.put(token, attempt);
        return attempt;
    }

    synchronized Attempt claim(Object token, InteractionSessions.Host host, Object manager,
            String pkg, String cls, int user, long now) {
        expire(now);
        var item = entries.get(token);
        if (item == null || item.claimed || item.manager != manager || !item.session.host().matches(host)
                || !item.target.packageName().equals(pkg) || !item.target.className().equals(cls)
                || item.target.userId() != user) return null;
        item.claimed = true;
        return item;
    }

    synchronized boolean matches(Attempt item, InteractionOperations.Target actual, long now) {
        return current(item, now) && item.target.equals(actual);
    }

    synchronized void finish(Attempt item, boolean policyBlocked, boolean accepted, long now) {
        if (!current(item, now)) return;
        item.finished = true;
        item.result = policyBlocked && accepted ? InteractionProtocol.ATTEMPT_UNKNOWN
                : policyBlocked ? InteractionProtocol.ATTEMPT_BLOCKED
                : accepted ? InteractionProtocol.ATTEMPT_PLATFORM_ACCEPTED : InteractionProtocol.ATTEMPT_PLATFORM_FAILED;
    }

    synchronized int take(Object token, InteractionSessions.Session owner, long now) {
        expire(now);
        var item = entries.get(token);
        if (item == null || item.session != owner) return InteractionProtocol.ATTEMPT_UNKNOWN;
        entries.remove(token);
        return item.finished ? item.result : InteractionProtocol.ATTEMPT_UNKNOWN;
    }

    synchronized void invalidate(InteractionSessions.Session session) {
        entries.values().removeIf(item -> item.session == session);
    }

    synchronized void discard(Object token, InteractionSessions.Session session) {
        var item = entries.get(token);
        if (item != null && item.session == session) entries.remove(token);
    }

    synchronized void clear() { entries.clear(); }
    synchronized void expire(long now) { entries.values().removeIf(item -> now >= item.expiresAt); }

    private boolean current(Attempt item, long now) {
        return item != null && entries.get(item.token) == item && item.claimed && !item.finished && now < item.expiresAt;
    }
}
