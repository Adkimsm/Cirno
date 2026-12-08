package nep.timeline.cirno.hooks.systemui.tile;

import java.util.IdentityHashMap;

import nep.timeline.cirno.binder.InteractionProtocol;

/** Only an authenticated policy result can defer this exact lifecycle manager's bind. */
final class TileDeferredBindings {
    static final int CAPACITY = 128;
    static final long TTL_MS = 5_000;
    record Entry(Object manager, String pkg, String cls, int user, Object session, long expiresAt) {}
    private final IdentityHashMap<Object, Entry> entries = new IdentityHashMap<>();

    synchronized void record(Object manager, String pkg, String cls, int user, Object session,
            int result, long now) {
        record(manager, pkg, cls, user, session, result, now, now + TTL_MS);
    }

    synchronized void record(Object manager, String pkg, String cls, int user, Object session,
            int result, long now, long expiresAt) {
        expire(now);
        if (manager == null || pkg == null || cls == null || user < 0 || session == null) return;
        if (result != InteractionProtocol.ATTEMPT_BLOCKED || now >= expiresAt) {
            entries.remove(manager);
            return;
        }
        if (entries.containsKey(manager) || entries.size() >= CAPACITY) return;
        entries.put(manager, new Entry(manager, pkg, cls, user, session, Math.min(expiresAt, now + TTL_MS)));
    }

    synchronized Entry take(Object manager, String pkg, String cls, int user, Object session, long now) {
        expire(now);
        Entry item = entries.remove(manager);
        return item != null && item.pkg().equals(pkg) && item.cls().equals(cls)
                && item.user() == user && item.session() == session ? item : null;
    }

    synchronized void remove(Object manager) { entries.remove(manager); }
    synchronized void clear() { entries.clear(); }
    private void expire(long now) { entries.values().removeIf(item -> now >= item.expiresAt()); }
}
