package io.github.adkimsm.cirno.services;

import android.os.SystemClock;

import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.BooleanSupplier;

import io.github.adkimsm.cirno.entity.AppState;
import io.github.adkimsm.cirno.entity.AudioEvidenceSnapshot;
import io.github.adkimsm.cirno.handlers.AudioHandler;

final class AudioPlaybackEvidenceState {
    private static final long START_GRACE_MS = AudioPlaybackEvidencePolicy.START_GRACE_MS;
    private static final long RECHECK_MS = AudioPlaybackEvidencePolicy.RECHECK_MS;
    private static final long DEFER_BUDGET_MS = AudioPlaybackEvidencePolicy.DEFER_BUDGET_MS;
    static final int MAX_TRACKED_PLAYER_EVENTS = 64;

    interface DelayedPost {
        boolean postDelayed(Runnable task, long delayMs);
    }

    final AppState appState;
    boolean stableSourceProven;
    private final Set<Integer> candidateIds = new HashSet<>();
    private final Map<Integer, Integer> lastPlayerEvents = new LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Integer, Integer> eldest) {
            return size() > MAX_TRACKED_PLAYER_EVENTS;
        }
    };
    boolean active;
    private boolean hasAudioEvidence;
    private long candidateSince;
    private long lastTrustedActive;
    private long snapshotAt;
    private long unknownSince;
    long revision;
    long playbackGeneration;
    long lastThawGeneration = -1;
    boolean stopDue;
    boolean candidateExpired;
    private boolean snapshotUnknown;
    private boolean unknownExpired;
    private boolean recheckPosted;
    boolean awaitingSnapshot;
    long deferDeadlineElapsed;
    long deferToken;
    boolean deferActive;
    private boolean deferBudgetUsed;
    boolean deferExpiryHandled;

    AudioPlaybackEvidenceState(AppState appState) {
        this(appState, false);
    }

    AudioPlaybackEvidenceState(AppState appState, boolean stableSourceProven) {
        this.appState = appState;
        this.stableSourceProven = stableSourceProven;
    }

    AudioEvidenceSnapshot snapshot() {
        return new AudioEvidenceSnapshot(active, hasAudioEvidence, snapshotUnknown, unknownExpired,
                deferActive, deferBudgetUsed, candidateSince, unknownSince, snapshotAt,
                revision, appState);
    }

    boolean canRelease() {
        boolean failedWithoutHistory = snapshotUnknown && unknownSince == 0
                && !hasAudioEvidence;
        return !awaitingSnapshot && !deferActive
                && (snapshotAt != 0 || failedWithoutHistory)
                && (!snapshotUnknown || unknownExpired || unknownSince == 0)
                && !hasAudioEvidence && !stopDue && !appState.hasAudioStop();
    }

    long unknownAnchor(long ignoredNow) {
        if (unknownSince != 0)
            return unknownSince;
        if (lastTrustedActive != 0)
            return lastTrustedActive;
        return candidateSince;
    }

    boolean applyUnknown(long now, long observedAt, long anchor) {
        if (unknownExpired)
            return false;
        if (unknownSince == 0 && anchor > 0)
            unknownSince = anchor;
        snapshotUnknown = true;
        snapshotAt = observedAt;
        if (unknownSince == 0
                || !AudioPlaybackEvidencePolicy.unknownExpired(unknownSince, now))
            return false;
        active = false;
        hasAudioEvidence = false;
        unknownExpired = true;
        stopDue = false;
        candidateExpired = false;
        lastTrustedActive = 0;
        candidateSince = 0;
        candidateIds.clear();
        snapshotAt = now;
        cancelDefer();
        appState.replaceAudioSnapshot(Collections.emptySet(), false);
        appState.setAudioStopPending(false);
        return true;
    }

    boolean playerEvent(int event, int interfaceId, long now) {
        boolean stateEvent = event != AudioHandler.PLAYER_UPDATE_DEVICE_ID
                && event != AudioHandler.PLAYER_UPDATE_PORT_ID;
        if (stateEvent) {
            Integer previous = lastPlayerEvents.put(interfaceId, event);
            if (previous != null && previous == event)
                return false;
        }
        if (event == AudioHandler.PLAYER_STATE_STARTED) {
            playbackGeneration++;
            boolean newCandidate = candidateIds.add(interfaceId);
            if (newCandidate && unknownExpired) {
                unknownExpired = false;
                unknownSince = 0;
                active = false;
            }
            hasAudioEvidence = true;
            if (newCandidate && candidateSince == 0)
                candidateSince = now;
        } else if (event == AudioHandler.PLAYER_STATE_PAUSED
                || event == AudioHandler.PLAYER_STATE_STOPPED
                || event == AudioHandler.PLAYER_STATE_RELEASED
                || event == AudioHandler.PLAYER_STATE_IDLE) {
            candidateIds.remove(interfaceId);
            if (candidateIds.isEmpty())
                candidateSince = 0;
        } else if (!stateEvent) {
            // Route/port updates always invalidate, even for the same state.
        } else {
            return false;
        }
        invalidateSnapshot();
        return true;
    }

    void invalidateSnapshot() {
        snapshotAt = 0;
        snapshotUnknown = true;
        if (!unknownExpired && unknownSince == 0)
            unknownSince = lastTrustedActive;
    }

    boolean applyTrustedSnapshot(Set<Integer> ids, boolean sessionActive, long now) {
        boolean wasPlaying = appState.isAudio();
        boolean hadCandidate = candidateSince != 0;
        boolean candidateTimedOut = hadCandidate && now - candidateSince >= START_GRACE_MS;
        active = !ids.isEmpty() || sessionActive;
        unknownSince = 0;
        unknownExpired = false;
        snapshotAt = now;
        snapshotUnknown = false;
        candidateExpired = false;
        if (active) {
            // A session-only resume has no AudioTrack START to renew the thaw generation.
            if (sessionActive && !wasPlaying && !hadCandidate)
                playbackGeneration++;
            lastTrustedActive = now;
            stopDue = false;
            deferActive = false;
            deferDeadlineElapsed = 0;
            deferToken++;
            deferBudgetUsed = false;
            deferExpiryHandled = false;
            candidateSince = 0;
            candidateIds.clear();
            hasAudioEvidence = true;
            appState.replaceAudioSnapshot(ids, true);
            return false;
        }
        lastTrustedActive = 0;
        boolean onlyCandidateExpired = false;
        if (candidateTimedOut) {
            candidateSince = 0;
            candidateIds.clear();
            onlyCandidateExpired = true;
        }
        hasAudioEvidence = !candidateIds.isEmpty();
        // Keep the last confirmed playback through a track gap, but never promote a START alone.
        appState.replaceAudioSnapshot(ids, wasPlaying && hasAudioEvidence);
        if (active)
            stopDue = false;
        if (hasAudioEvidence) {
            candidateExpired = false;
            return false;
        }
        if (wasPlaying || stopDue || appState.hasRestoredAudioStop()) {
            candidateExpired = false;
            stopDue = false;
            appState.setAudioStopPending(true);
            return true;
        }
        if (onlyCandidateExpired && !appState.hasAudioStop()) {
            // START-only candidate expiry restores the already-due freeze evaluation without
            // inventing a full user delay or a confirmed-stop obligation.
            candidateExpired = true;
            return true;
        }
        return false;
    }

    int lastPlayerEventCountForTest() {
        return lastPlayerEvents.size();
    }

    long playbackGeneration() {
        synchronized (AudioPlaybackEvidence.LOCK) {
            return playbackGeneration;
        }
    }

    boolean candidateExpired() {
        return candidateExpired;
    }

    boolean canDefer(boolean stableSourceProven, boolean configAllowed) {
        return AudioPlaybackEvidencePolicy.deferEligible(stableSourceProven, true,
                configAllowed, snapshotAt != 0, lastTrustedActive != 0, snapshotUnknown,
                unknownExpired, deferBudgetUsed);
    }

    /** Returns the fixed deadline for this round, or 0 when no budget is available. */
    long beginDefer(long firstRequestElapsed, long now) {
        if (deferActive)
            return deferDeadlineElapsed;
        if (deferBudgetUsed || firstRequestElapsed <= 0)
            return 0;
        deferBudgetUsed = true;
        deferActive = true;
        deferDeadlineElapsed = firstRequestElapsed + DEFER_BUDGET_MS;
        deferExpiryHandled = false;
        deferToken++;
        return deferDeadlineElapsed;
    }

    void cancelDefer() {
        if (deferActive || deferDeadlineElapsed != 0) {
            deferActive = false;
            deferDeadlineElapsed = 0;
            deferToken++;
        }
    }

    boolean expireDefer(long now) {
        if (!deferActive || now < deferDeadlineElapsed)
            return false;
        deferActive = false;
        deferDeadlineElapsed = 0;
        deferToken++;
        deferExpiryHandled = true;
        return true;
    }

    boolean deferExpiryHandled() {
        return deferExpiryHandled;
    }

    void scheduleStop(DelayedPost queue, long expectedPlaybackGeneration, long delayMs,
            BooleanSupplier isCurrent, BooleanSupplier allowed, Runnable freeze) {
        synchronized (AudioPlaybackEvidence.LOCK) {
            if (!isCurrent.getAsBoolean())
                return;
            long effectiveDelay = delayMs;
            long deadline = appState.getAudioStopDeadline();
            if (deadline > 0)
                effectiveDelay = Math.max(0L, deadline - SystemClock.uptimeMillis());
            if (appState.isVisible() || (appState.isAudio() && allowed.getAsBoolean())
                    || !queue.postDelayed(() -> {
                synchronized (AudioPlaybackEvidence.LOCK) {
                    if (!isCurrent.getAsBoolean())
                        return;
                    if (!appState.isVisible() && allowed.getAsBoolean() && !appState.isAudio()
                            && playbackGeneration != expectedPlaybackGeneration
                            && (snapshotUnknown || hasAudioEvidence)) {
                        // Keep the elapsed deadline until the resumed player is resolved.
                        stopDue = true;
                        return;
                    }
                    appState.setAudioStopPending(false);
                    if (appState.isVisible() || (appState.isAudio() && allowed.getAsBoolean()))
                        return;
                }
                freeze.run();
            }, effectiveDelay))
                appState.setAudioStopPending(false);
        }
    }

    boolean needsRecheck() {
        return needsRecheck(stableSourceProven);
    }

    boolean needsRecheck(boolean stableSourceProven) {
        return AudioPlaybackEvidencePolicy.needsRecheck(stableSourceProven, active,
                snapshotUnknown, candidateSince, unknownSince, unknownExpired);
    }

    // Under AudioPlaybackEvidence.LOCK. Keep the earliest timer; player events still enqueue immediately.
    void scheduleRecheck(DelayedPost queue, BooleanSupplier isCurrent, Runnable enqueue) {
        if (recheckPosted || !needsRecheck())
            return;
        recheckPosted = queue.postDelayed(() -> {
            synchronized (AudioPlaybackEvidence.LOCK) {
                recheckPosted = false;
                if (needsRecheck() && isCurrent.getAsBoolean())
                    enqueue.run();
            }
        }, RECHECK_MS);
    }
}
