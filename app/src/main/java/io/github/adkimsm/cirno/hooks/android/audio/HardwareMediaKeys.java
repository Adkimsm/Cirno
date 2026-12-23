package io.github.adkimsm.cirno.hooks.android.audio;

import android.os.Process;
import android.view.KeyEvent;

import java.util.HashMap;
import java.util.Map;

/** Input-policy evidence follows the platform's event ID across its asynchronous handler. */
final class HardwareMediaKeys {
    private static final int CAPACITY = 128;
    private static final long TTL = 5_000;
    private final Map<Integer, Observed> events = new HashMap<>();

    record Event(int id, int device, int code, int action, int repeat, long down, long time) {}
    private enum State { OBSERVED, ARMED, CONSUMED, PAIRED, INVALID, TRANSFORMED }
    private record Observed(Event event, long epoch, State state, Object origin, int root, boolean dispatched) {
        Observed(Event event, long epoch, State state, Object origin, int root) { this(event, epoch, state, origin, root, false); }
        Observed(Event event, long epoch, State state, Object origin) { this(event, epoch, state, origin, event.id()); }
        Observed(Event event, long epoch, State state) { this(event, epoch, state, null); }
    }

    synchronized void observe(Event event, long epoch, long uptime) {
        prune(epoch, uptime);
        if (fresh(event, uptime) && events.size() < CAPACITY)
            events.putIfAbsent(event.id(), new Observed(event, epoch, State.OBSERVED));
    }

    synchronized void arm(Event event, long epoch, long uptime) {
        prune(epoch, uptime);
        var previous = events.get(event.id());
        if (previous != null && previous.state() == State.OBSERVED && previous.event().equals(event))
            events.put(event.id(), new Observed(event, epoch, State.ARMED));
    }

    /** Only the policy's real repeat callback may derive an event from its saved physical DOWN. */
    synchronized void armRepeat(Event down, Event repeat, long epoch, long uptime) {
        prune(epoch, uptime);
        var original = events.get(down.id());
        if (original == null || original.origin() != null || original.state() != State.CONSUMED
                || !original.event().equals(down) || down.repeat() != 0 || repeat.repeat() <= 0 || repeat.action() != KeyEvent.ACTION_DOWN
                || !sameKey(down, repeat, true) || !fresh(repeat, uptime) || events.size() >= CAPACITY) return;
        events.putIfAbsent(repeat.id(), new Observed(repeat, epoch, State.ARMED));
    }

    synchronized boolean take(Event event, long epoch, long uptime, int uid, int pid, int localPid) {
        if (uid != Process.SYSTEM_UID || pid <= 0 || pid != localPid) return false;
        prune(epoch, uptime);
        var previous = events.get(event.id());
        if (previous == null || previous.origin() != null || previous.state() != State.ARMED || !previous.event().equals(event)) return false;
        return consume(event, null, epoch, true);
    }

    synchronized void observeBluetooth(Event event, Object origin, long epoch, long uptime) {
        prune(epoch, uptime);
        if (origin != null && freshBluetooth(event, uptime) && events.size() < CAPACITY)
            events.putIfAbsent(event.id(), new Observed(event, epoch, State.ARMED, origin));
    }

    synchronized Object bluetoothOrigin(Event event, long epoch, long uptime) {
        prune(epoch, uptime);
        var observed = events.get(event.id());
        return observed != null && observed.event().equals(event) && observed.state() == State.ARMED
                ? observed.origin() : null;
    }

    synchronized boolean takeBluetooth(Event event, Object origin, long epoch, long uptime) {
        prune(epoch, uptime);
        var observed = events.get(event.id());
        if (origin == null || observed == null || observed.origin() != origin || observed.state() != State.ARMED
                || !observed.event().equals(event)) return false;
        // AVRCP constructs DOWN and UP separately, so their downTime need not be equal.
        return consume(event, origin, epoch, false);
    }

    private boolean consume(Event event, Object origin, long epoch, boolean physical) {
        Observed root = null;
        for (var candidate : events.values()) {
            var down = candidate.event();
            if (java.util.Objects.equals(origin, candidate.origin()) && candidate.state() == State.CONSUMED
                    && down.action() == KeyEvent.ACTION_DOWN && down.repeat() == 0 && down.id() != event.id()
                    && sameKey(down, event, physical)) {
                if (root != null) {
                    events.put(event.id(), new Observed(event, epoch, State.INVALID, origin));
                    return false;
                }
                root = candidate;
            }
        }
        // A failed or out-of-order subevent is consumed too; it cannot be retried later.
        events.put(event.id(), new Observed(event, epoch, State.INVALID, origin));
        if (event.action() == KeyEvent.ACTION_DOWN && event.repeat() == 0) {
            if (root != null) return false;
            events.put(event.id(), new Observed(event, epoch, State.CONSUMED, origin));
            return true;
        }
        if (root == null) return false;
        if (event.action() == KeyEvent.ACTION_UP) {
            events.put(root.event().id(), new Observed(root.event(), epoch, State.PAIRED, root.origin(), root.root(), root.dispatched()));
            events.put(event.id(), new Observed(event, epoch, State.PAIRED, origin, root.event().id()));
            return true;
        }
        int latest = 0;
        for (var candidate : events.values()) {
            if (candidate.root() == root.event().id() && candidate.state() == State.CONSUMED)
                latest = Math.max(latest, candidate.event().repeat());
        }
        if (event.repeat() <= latest) return false;
        events.put(event.id(), new Observed(event, epoch, State.CONSUMED, origin, root.event().id()));
        return true;
    }

    private static boolean sameKey(Event down, Event event, boolean physical) {
        return down.device() == event.device() && down.code() == event.code() && down.time() <= event.time()
                && (!physical || down.down() == event.down());
    }

    /** A platform tap transformation may use the authenticated UP exactly once. */
    synchronized boolean takeTransformation(Event event, Object origin, long epoch, long uptime) {
        prune(epoch, uptime);
        var observed = events.get(event.id());
        if (observed == null || observed.dispatched() || !java.util.Objects.equals(origin, observed.origin()) || !observed.event().equals(event)
                || observed.state() != State.PAIRED || event.action() != KeyEvent.ACTION_UP) return false;
        var down = events.get(observed.root());
        if (down == null || down.dispatched()) return false;
        events.put(down.event().id(), new Observed(down.event(), epoch, State.TRANSFORMED, down.origin(), down.root()));
        events.put(event.id(), new Observed(event, epoch, State.TRANSFORMED, origin, observed.root()));
        return true;
    }

    synchronized Object authenticatedOrigin(Event event, long epoch, long uptime) {
        prune(epoch, uptime);
        var observed = events.get(event.id());
        return observed != null && observed.event().equals(event) ? observed.origin() : null;
    }

    synchronized boolean takeDispatch(Event event, Object origin, long epoch, long uptime) {
        prune(epoch, uptime);
        var observed = events.get(event.id());
        if (observed == null || observed.dispatched() || !java.util.Objects.equals(origin, observed.origin())
                || !observed.event().equals(event) || observed.state() != State.CONSUMED && observed.state() != State.PAIRED) return false;
        events.put(event.id(), new Observed(event, epoch, observed.state(), observed.origin(), observed.root(), true));
        return true;
    }

    synchronized void clear() { events.clear(); }

    private void prune(long epoch, long uptime) {
        events.values().removeIf(entry -> entry.epoch() != epoch
                || !(entry.origin() == null ? fresh(entry.event(), uptime) : freshBluetooth(entry.event(), uptime)));
    }

    private static boolean fresh(Event event, long uptime) {
        return event.device() >= 0 && freshBluetooth(event, uptime);
    }

    private static boolean freshBluetooth(Event event, long uptime) {
        return event.repeat() >= 0 && (event.action() == KeyEvent.ACTION_DOWN || event.action() == KeyEvent.ACTION_UP)
                && event.time() >= event.down() && uptime >= event.time() && uptime - event.time() < TTL;
    }
}
