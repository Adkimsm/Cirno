package io.github.adkimsm.cirno.services;

import java.util.ArrayDeque;
import java.util.Deque;

import io.github.adkimsm.cirno.entity.AppRecord;
import io.github.adkimsm.cirno.entity.AppState;

/** A synchronous request context. Nested framework calls use a per-thread stack. */
public final class BackgroundStartScope implements AutoCloseable {
    private static final ThreadLocal<Deque<BackgroundStartScope>> SCOPES = new ThreadLocal<>();

    private final int callerUid;
    private final int callerPid;
    private final String targetPackage;
    private final int targetUserId;
    private final long epoch;
    private final AppRecord appRecord;
    private final AppState appState;
    private final Boolean frozenSnapshot;
    private final Object operationIdentity;
    private boolean closed;

    private BackgroundStartScope(int callerUid, int callerPid, String targetPackage,
            int targetUserId, long epoch, AppRecord appRecord, Boolean frozenSnapshot,
            Object operationIdentity) {
        this.callerUid = callerUid;
        this.callerPid = callerPid;
        this.targetPackage = targetPackage;
        this.targetUserId = targetUserId;
        this.epoch = epoch;
        this.appRecord = appRecord;
        this.appState = appRecord == null ? null : appRecord.getAppState();
        this.frozenSnapshot = frozenSnapshot;
        this.operationIdentity = operationIdentity;
    }

    public static BackgroundStartScope open(int callerUid, int callerPid, String targetPackage,
            int targetUserId, AppRecord appRecord, Boolean frozenSnapshot,
            Object operationIdentity) {
        BackgroundStartScope scope = new BackgroundStartScope(callerUid, callerPid, targetPackage,
                targetUserId, BackgroundStartRuntime.currentEpoch(), appRecord, frozenSnapshot,
                operationIdentity);
        Deque<BackgroundStartScope> scopes = SCOPES.get();
        if (scopes == null) {
            scopes = new ArrayDeque<>();
            SCOPES.set(scopes);
        }
        scopes.push(scope);
        return scope;
    }

    public static BackgroundStartScope current() {
        Deque<BackgroundStartScope> scopes = SCOPES.get();
        return scopes == null ? null : scopes.peek();
    }

    public int callerUid() {
        return callerUid;
    }

    public int callerPid() {
        return callerPid;
    }

    public String targetPackage() {
        return targetPackage;
    }

    public int targetUserId() {
        return targetUserId;
    }

    public long epoch() {
        return epoch;
    }

    public AppRecord appRecord() {
        return appRecord;
    }

    public AppState appState() {
        return appState;
    }

    public Boolean frozenSnapshot() {
        return frozenSnapshot;
    }

    public Object operationIdentity() {
        return operationIdentity;
    }

    public boolean isCurrentEpoch() {
        return BackgroundStartRuntime.currentEpoch() == epoch;
    }

    @Override
    public void close() {
        if (closed)
            return;
        closed = true;
        Deque<BackgroundStartScope> scopes = SCOPES.get();
        if (scopes == null)
            return;
        scopes.remove(this);
        if (scopes.isEmpty())
            SCOPES.remove();
    }
}
