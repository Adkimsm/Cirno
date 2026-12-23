package io.github.adkimsm.cirno.services;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Pure ownership table for active-session listeners and per-session MediaController callbacks.
 * A (userId, token) key has at most one pending or active registration; stale generations are
 * rejected without deleting a newer slot.
 */
final class AudioSessionSubscriptions {
    static final int MAX_SESSIONS = 256;

    record Key(int userId, Object token) {
    }

    static final class Registration {
        final Key key;
        final Object controller;
        final Object callback;
        final long generation;
        final String packageName;

        Registration(Key key, Object controller, Object callback, long generation,
                String packageName) {
            this.key = key;
            this.controller = controller;
            this.callback = callback;
            this.generation = generation;
            this.packageName = packageName;
        }
    }

    enum Completion { ACCEPTED, STALE_UNBIND, MISSING }

    static final class Diff {
        final List<Registration> removed = new ArrayList<>();
        final Map<Object, Object> added = new LinkedHashMap<>();
        final List<Object> changedTokens = new ArrayList<>();
    }

    private static final class Slot {
        final Key key;
        final Object controller;
        final Object callback;
        final long generation;
        final String packageName;
        boolean active;

        Slot(Key key, Object controller, Object callback, long generation, String packageName) {
            this.key = key;
            this.controller = controller;
            this.callback = callback;
            this.generation = generation;
            this.packageName = packageName;
        }

        Registration registration() {
            return new Registration(key, controller, callback, generation, packageName);
        }
    }

    private final Object lock = new Object();
    private final Map<Key, Slot> slots = new HashMap<>();
    private long generation;

    long generation() {
        synchronized (lock) {
            return generation;
        }
    }

    /** Starts a new lifecycle generation and returns every old registration for unbinding. */
    List<Registration> reset() {
        synchronized (lock) {
            generation++;
            List<Registration> old = new ArrayList<>(slots.size());
            for (Slot slot : slots.values())
                old.add(slot.registration());
            slots.clear();
            return old;
        }
    }

    boolean reserve(Key key, Object controller, Object callback, String packageName,
            long expectedGeneration) {
        if (key == null || controller == null || callback == null)
            return false;
        synchronized (lock) {
            if (expectedGeneration != generation)
                return false;
            if (slots.containsKey(key))
                return false;
            if (slots.size() >= MAX_SESSIONS)
                return false;
            slots.put(key, new Slot(key, controller, callback, expectedGeneration, packageName));
            return true;
        }
    }

    Completion complete(Key key, long expectedGeneration, Object controller) {
        synchronized (lock) {
            Slot slot = slots.get(key);
            if (expectedGeneration != generation || slot == null
                    || slot.controller != controller || slot.generation != expectedGeneration
                    || slot.active)
                return Completion.STALE_UNBIND;
            slot.active = true;
            return Completion.ACCEPTED;
        }
    }

    void fail(Key key, long expectedGeneration, Object controller) {
        synchronized (lock) {
            Slot slot = slots.get(key);
            if (slot != null && slot.controller == controller
                    && slot.generation == expectedGeneration && !slot.active)
                slots.remove(key);
        }
    }

    Registration remove(Key key) {
        synchronized (lock) {
            Slot slot = slots.remove(key);
            return slot == null ? null : slot.registration();
        }
    }

    /** Removes a destroyed session only when the callback belongs to the current slot. */
    Registration destroy(Key key, long expectedGeneration, Object controller) {
        synchronized (lock) {
            Slot slot = slots.get(key);
            if (slot == null || slot.generation != expectedGeneration
                    || (controller != null && slot.controller != controller))
                return null;
            slots.remove(key);
            return slot.registration();
        }
    }

    boolean isCurrent(Key key, long expectedGeneration) {
        return ownsCallback(key, expectedGeneration, null);
    }

    boolean ownsCallback(Key key, long expectedGeneration, Object callback) {
        synchronized (lock) {
            Slot slot = slots.get(key);
            return slot != null && slot.active && slot.generation == expectedGeneration
                    && (callback == null || slot.callback == callback)
                    && expectedGeneration == generation;
        }
    }

    boolean isRegistered(Key key) {
        synchronized (lock) {
            Slot slot = slots.get(key);
            return slot != null && slot.active;
        }
    }

    int size() {
        synchronized (lock) {
            return slots.size();
        }
    }

    /**
     * Diffs one user's active session list by token. Existing tokens are kept (a new controller
     * object is not a new session); removed tokens are returned for unbinding; new tokens are
     * returned for reservation/registration.
     */
    Diff diffUser(int userId, Map<Object, Object> controllersByToken,
            Set<Object> changedTokens) {
        Diff diff = new Diff();
        synchronized (lock) {
            List<Key> remove = new ArrayList<>();
            for (Slot slot : slots.values()) {
                if (slot.key.userId != userId)
                    continue;
                if (!controllersByToken.containsKey(slot.key.token))
                    remove.add(slot.key);
            }
            for (Key key : remove) {
                Slot slot = slots.remove(key);
                if (slot != null)
                    diff.removed.add(slot.registration());
            }
            for (Object token : controllersByToken.keySet()) {
                Key key = new Key(userId, token);
                if (!slots.containsKey(key))
                    diff.added.put(token, controllersByToken.get(token));
                else if (changedTokens != null && changedTokens.contains(token))
                    diff.changedTokens.add(token);
            }
        }
        return diff;
    }

    List<Registration> registrationsForPackage(int userId, String packageName) {
        synchronized (lock) {
            List<Registration> result = new ArrayList<>();
            for (Slot slot : slots.values()) {
                if (slot.key.userId == userId && packageName != null
                        && packageName.equals(slot.packageName))
                    result.add(slot.registration());
            }
            return result;
        }
    }

    List<Registration> removePackage(int userId, String packageName) {
        synchronized (lock) {
            List<Registration> removed = new ArrayList<>();
            List<Key> keys = new ArrayList<>();
            for (Slot slot : slots.values()) {
                if (slot.key.userId == userId && packageName != null
                        && packageName.equals(slot.packageName))
                    keys.add(slot.key);
            }
            for (Key key : keys) {
                Slot slot = slots.remove(key);
                if (slot != null)
                    removed.add(slot.registration());
            }
            return removed;
        }
    }

    List<Registration> removeUser(int userId) {
        synchronized (lock) {
            List<Registration> removed = new ArrayList<>();
            List<Key> keys = new ArrayList<>();
            for (Slot slot : slots.values()) {
                if (slot.key.userId == userId)
                    keys.add(slot.key);
            }
            for (Key key : keys) {
                Slot slot = slots.remove(key);
                if (slot != null)
                    removed.add(slot.registration());
            }
            return removed;
        }
    }

    List<Registration> allRegistrations() {
        synchronized (lock) {
            List<Registration> result = new ArrayList<>(slots.size());
            for (Slot slot : slots.values())
                result.add(slot.registration());
            return result;
        }
    }
}
