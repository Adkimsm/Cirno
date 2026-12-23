package io.github.adkimsm.cirno.services;

import android.os.IBinder;

/** One death recipient per distinct live listener Binder, independently of exemption transitions. */
final class LocationListenerDeath implements IBinder.DeathRecipient {
    private final IBinder binder;
    private final java.util.function.Consumer<LocationListenerDeath> onDeath;
    private boolean linked;
    private boolean closed;
    private boolean dead;

    LocationListenerDeath(IBinder binder, java.util.function.Consumer<LocationListenerDeath> onDeath) {
        this.binder = binder;
        this.onDeath = onDeath;
    }

    boolean link() {
        synchronized (this) {
            if (closed) return false;
        }
        try {
            binder.linkToDeath(this, 0);
        } catch (Throwable error) {
            binderDied();
            return false;
        }
        boolean unlink;
        synchronized (this) {
            linked = true;
            unlink = closed;
        }
        if (unlink) {
            close();
            return false;
        }
        if (!binder.isBinderAlive()) binderDied();
        return alive();
    }

    synchronized boolean alive() { return linked && !closed && !dead; }

    @Override public void binderDied() {
        synchronized (this) {
            if (closed || dead) return;
            dead = true;
        }
        // Never hold the recipient monitor while taking the evidence-index lock.
        onDeath.accept(this);
    }

    void close() {
        boolean unlink;
        synchronized (this) {
            closed = true;
            unlink = linked;
            linked = false;
        }
        if (unlink) {
            try { binder.unlinkToDeath(this, 0); }
            catch (Throwable ignored) { }
        }
    }
}
