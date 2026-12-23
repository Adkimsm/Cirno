package io.github.adkimsm.cirno.services;

/** Lifecycle epoch and readiness for the new component-start adapters. */
public final class BackgroundStartRuntime {
    public enum State {
        STOPPED,
        INSTALLING,
        READY,
        STOPPING
    }

    private static long epoch;
    private static State state = State.STOPPED;

    private BackgroundStartRuntime() {
    }

    public static synchronized long beginInstallation() {
        epoch++;
        state = State.INSTALLING;
        return epoch;
    }

    public static synchronized boolean markReady(long expectedEpoch) {
        if (epoch != expectedEpoch || state != State.INSTALLING)
            return false;
        state = State.READY;
        return true;
    }

    /** Losing a required source disables enforcement without invalidating installed adapters. */
    public static synchronized boolean suspend(long expectedEpoch) {
        if (epoch != expectedEpoch || (state != State.READY && state != State.INSTALLING))
            return false;
        state = State.INSTALLING;
        return true;
    }

    /** Stops accepting old work before returning the new invalidating epoch. */
    public static synchronized long beginStopping() {
        state = State.STOPPING;
        return ++epoch;
    }

    public static synchronized void markStopped(long expectedEpoch) {
        if (epoch == expectedEpoch && state == State.STOPPING)
            state = State.STOPPED;
    }

    public static synchronized long currentEpoch() {
        return epoch;
    }

    public static synchronized State currentState() {
        return state;
    }

    public static synchronized boolean isReady(long expectedEpoch) {
        return epoch == expectedEpoch && state == State.READY;
    }
}
