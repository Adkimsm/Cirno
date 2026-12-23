package io.github.adkimsm.cirno.services;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;

/** Synchronous association only. Captured framework arguments are evidence, not authorization. */
public final class MediaDispatchScope implements AutoCloseable {
    public record Input(int uid, int pid, long downTime, long eventTime, int action,
            int keyCode, int repeatCount, int deviceId, long epoch) {
        public boolean matches(long downTime, long eventTime, int action, int keyCode,
                int repeatCount, int deviceId, long currentEpoch, long uptime) {
            return uid >= 0 && pid > 0 && epoch == currentEpoch && uptime >= eventTime
                    && uptime - eventTime <= 5_000L && this.downTime == downTime
                    && this.eventTime == eventTime && this.action == action
                    && this.keyCode == keyCode && this.repeatCount == repeatCount
                    && this.deviceId == deviceId;
        }
    }

    private static final ThreadLocal<MediaDispatchScope> CURRENT = new ThreadLocal<>();
    private final MediaDispatchScope previous;
    private final Input input;
    private final boolean hardware;
    private final Set<Object> targets;

    private MediaDispatchScope(Input input, boolean dispatch, boolean hardware) {
        previous = CURRENT.get();
        this.input = dispatch || previous == null ? input : previous.input;
        this.hardware = dispatch ? hardware : previous != null && previous.hardware;
        targets = dispatch || previous == null
                ? Collections.newSetFromMap(new IdentityHashMap<>()) : previous.targets;
        CURRENT.set(this);
    }

    public static MediaDispatchScope dispatch(Input input) {
        return dispatch(input, false);
    }

    public static MediaDispatchScope dispatch(Input input, boolean hardware) {
        return new MediaDispatchScope(input, true, hardware);
    }

    public static MediaDispatchScope control() {
        return new MediaDispatchScope(null, false, false);
    }

    public static MediaDispatchScope current() {
        return CURRENT.get();
    }

    public Input input() {
        return input;
    }

    public boolean hardware() { return hardware; }

    public boolean claimTarget(Object target) {
        return target != null && targets.add(target);
    }

    @Override
    public void close() {
        if (previous == null)
            CURRENT.remove();
        else
            CURRENT.set(previous);
    }
}
