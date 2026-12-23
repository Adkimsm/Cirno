package io.github.adkimsm.cirno.hooks.systemui.tile;

import java.util.IdentityHashMap;

/** A queued platform bind is work, not a click or an authorization. */
final class TileBindDispatch {
    static final int CAPACITY = 128;
    private final IdentityHashMap<Object, Object> pending = new IdentityHashMap<>();

    synchronized Object enqueue(Object manager) {
        if (manager == null || (!pending.containsKey(manager) && pending.size() >= CAPACITY)) return null;
        Object ticket = new Object();
        pending.put(manager, ticket);
        return ticket;
    }

    synchronized boolean take(Object manager, Object ticket) {
        if (ticket == null || pending.get(manager) != ticket) return false;
        pending.remove(manager);
        return true;
    }

    synchronized Object remove(Object manager) { return pending.remove(manager); }
    synchronized java.util.Map<Object, Object> drain() {
        var result = new IdentityHashMap<>(pending);
        pending.clear();
        return result;
    }
    synchronized void clear() { pending.clear(); }
}
