package io.github.adkimsm.cirno.binder;

import java.util.IdentityHashMap;

/** One-use source evidence captured after WMS accepted this click's QS dialog token. */
final class TileClickEvidence {
    static final long TTL_MS = 5_000;
    static final class Proof {
        final Object nonce, dialog, manager, sender;
        final InteractionSessions.Session session;
        final String pkg, cls;
        final int user;
        final long expiresAt;
        Object windowService, window;
        volatile boolean valid = true;
        Proof(Object nonce, InteractionSessions.Session session, Object dialog, Object manager,
                String pkg, String cls, int user, Object sender, long now) {
            this.nonce = nonce; this.session = session; this.dialog = dialog; this.manager = manager;
            this.pkg = pkg; this.cls = cls; this.user = user; expiresAt = now + TTL_MS;
            this.sender = sender;
        }
    }
    private final IdentityHashMap<Object, Proof> entries = new IdentityHashMap<>();
    private final IdentityHashMap<Object, Proof> active = new IdentityHashMap<>();

    synchronized boolean record(Object nonce, InteractionSessions.Session session, Object dialog, Object manager,
            String pkg, String cls, int user, Object sender, long now) {
        expire(now);
        if (nonce == null || session == null || dialog == null || manager == null || pkg == null || cls == null
                || user < 0 || entries.containsKey(nonce)
                || (!active.containsKey(dialog) && active.size() >= InteractionOperations.GLOBAL_CAPACITY)) return false;
        int count = 0;
        for (var item : active.values())
            if (item.session == session && item.dialog != dialog && ++count >= InteractionOperations.HOST_CAPACITY) return false;
        // A token may be reused by CustomTile, but each actual click replaces its prior evidence.
        Proof previous = active.get(dialog);
        if (previous != null) previous.valid = false;
        entries.values().removeIf(p -> p.session == session && p.dialog == dialog);
        Proof proof = new Proof(nonce, session, dialog, manager, pkg, cls, user, sender, now);
        entries.put(nonce, proof);
        active.put(dialog, proof);
        return true;
    }

    synchronized Proof candidate(Object nonce, int uid, int pid, Object dialog, long now) {
        expire(now);
        var item = entries.get(nonce);
        return item != null && item.valid && item.dialog == dialog && item.window == null
                && item.session.host().uid() == uid && item.session.host().pid() == pid ? item : null;
    }

    synchronized boolean confirm(Proof item, Object service, Object window, long now) {
        if (item == null || !item.valid || entries.get(item.nonce) != item || now >= item.expiresAt || item.window != null
                || service == null || window == null) return false;
        item.windowService = service;
        item.window = window;
        return true;
    }

    synchronized Proof take(Object nonce, InteractionSessions.Session session, Object dialog, Object manager, long now) {
        expire(now);
        var item = entries.get(nonce);
        if (item == null || !item.valid || item.session != session || item.dialog != dialog || item.manager != manager || item.window == null) return null;
        entries.remove(nonce);
        return item;
    }

    synchronized void removeDialog(Object dialog) {
        Proof old = active.remove(dialog);
        if (old != null) { old.valid = false; entries.remove(old.nonce); }
    }
    synchronized void invalidate(InteractionSessions.Session session) {
        active.values().removeIf(p -> { if (p.session != session) return false; p.valid = false; entries.remove(p.nonce); return true; });
    }
    synchronized void clear() { active.values().forEach(p -> p.valid = false); active.clear(); entries.clear(); }
    synchronized void expire(long now) {
        entries.values().removeIf(p -> now >= p.expiresAt);
        active.values().removeIf(p -> { if (now < p.expiresAt + InteractionOperations.CLAIM_WINDOW_MS) return false; p.valid = false; return true; });
    }
}
