package io.github.adkimsm.cirno.services;

import java.util.IdentityHashMap;
import java.util.function.Predicate;

/** A platform-created continuation belongs to one intermediate page and one original target. */
public final class SystemActivityContinuation<T> {
    private record Entry<T>(Object page, T target, long epoch, long expiresAt) {}
    private final IdentityHashMap<Object, Entry<T>> entries = new IdentityHashMap<>();

    public synchronized boolean put(Object sender, Object page, T target, long epoch, long now) {
        prune(epoch, now);
        if (sender == null || page == null || target == null || entries.containsKey(sender) || entries.size() >= 256) return false;
        entries.put(sender, new Entry<>(page, target, epoch, now + 120_000L));
        return true;
    }

    public synchronized T take(Object sender, long epoch, long now, Predicate<Object> pageMatches) {
        prune(epoch, now);
        var entry = entries.get(sender);
        if (entry == null || !pageMatches.test(entry.page())) return null;
        entries.remove(sender);
        return entry.target();
    }

    public synchronized T peek(Object sender, long epoch, long now, Predicate<Object> pageMatches) {
        prune(epoch, now);
        var entry = entries.get(sender);
        return entry != null && pageMatches.test(entry.page()) ? entry.target() : null;
    }

    public synchronized boolean contains(Object sender, long epoch, long now) {
        prune(epoch, now);
        return entries.containsKey(sender);
    }

    public synchronized boolean containsPage(Object page, long epoch, long now) {
        prune(epoch, now);
        return entries.values().stream().anyMatch(entry -> entry.page() == page);
    }

    public synchronized boolean isEmpty(long epoch, long now) {
        prune(epoch, now);
        return entries.isEmpty();
    }

    public synchronized void removePage(Object page) { entries.values().removeIf(entry -> entry.page() == page); }
    public synchronized void clear() { entries.clear(); }
    private void prune(long epoch, long now) {
        entries.values().removeIf(entry -> entry.epoch() != epoch || now >= entry.expiresAt());
    }
}
