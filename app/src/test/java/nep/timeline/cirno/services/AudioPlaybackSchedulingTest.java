package nep.timeline.cirno.services;

import org.junit.Test;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;

import nep.timeline.cirno.entity.AppState;
import nep.timeline.cirno.handlers.AudioHandler;
import nep.timeline.cirno.services.AudioPlaybackEvidence.Evidence;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

public class AudioPlaybackSchedulingTest {
    private final ArrayDeque<Runnable> timers = new ArrayDeque<>();
    private final List<Evidence> queries = new ArrayList<>();
    private boolean allowed = true;

    private boolean post(Runnable task, long delayMs) {
        assertEquals(250L, delayMs);
        return timers.add(task);
    }

    private void schedule(Evidence evidence) {
        evidence.scheduleRecheck(this::post, () -> allowed, () -> queries.add(evidence));
    }

    @Test
    public void fullTableReclaimsCancelledStopsButKeepsLivePlayersAndPendingStops() {
        IdentityHashMap<AppState, Evidence> tracked = new IdentityHashMap<>();
        for (int i = 0; i < AudioPlaybackEvidence.MAX_TRACKED_RECORDS; i++) {
            AppState state = new AppState();
            Evidence evidence = new Evidence(state);
            evidence.applyTrustedSnapshot(Set.of(i), false, 1_000);
            tracked.put(state, evidence);
        }
        var stopped = tracked.entrySet().iterator().next();
        AppState stoppedState = stopped.getKey();
        assertTrue(stopped.getValue().applyTrustedSnapshot(Set.of(), false, 1_100));
        assertFalse(AudioPlaybackEvidence.makeRoom(tracked.values()));
        stoppedState.setAudioStopPending(false); // Freezer cancelled the callback.
        assertTrue(AudioPlaybackEvidence.makeRoom(tracked.values()));
        assertFalse(tracked.containsKey(stoppedState));
        assertEquals(AudioPlaybackEvidence.MAX_TRACKED_RECORDS - 1, tracked.size());

        AppState next = new AppState();
        Evidence player = new Evidence(next);
        tracked.put(next, player);
        player.playerEvent(AudioHandler.PLAYER_STATE_STARTED, 42, 1_200);
        player.applyTrustedSnapshot(Set.of(), false, 1_250);
        assertFalse(AudioPlaybackEvidence.makeRoom(tracked.values()));
        player.applyTrustedSnapshot(Set.of(), false, 3_200);
        assertTrue(AudioPlaybackEvidence.makeRoom(tracked.values()));
        assertFalse(tracked.containsKey(next));
    }

    @Test
    public void eventsKeepEarliestTimerAndOnlyOneChainPerRecord() {
        Evidence a = new Evidence(new AppState());
        Evidence b = new Evidence(new AppState());
        a.applyTrustedSnapshot(Set.of(1), false, 1_000);
        schedule(a);
        Runnable first = timers.element();
        b.applyTrustedSnapshot(Set.of(2), false, 1_010);
        schedule(b);
        for (long now = 1_020; now < 1_250; now += 10) {
            a.invalidateSnapshot();
            a.applyTrustedSnapshot(Set.of(1), false, now);
            schedule(a);
        }
        assertSame(first, timers.element());
        assertEquals(2, timers.size());
        timers.remove().run();
        timers.remove().run();
        assertEquals(List.of(a, b), queries);
        for (int i = 0; i < 100; i++) {
            schedule(a);
            assertEquals(1, timers.size());
            timers.remove().run();
        }
        assertEquals(102, queries.size());
    }

    @Test
    public void trustedStopClearsUnknownAndSilencesOutstandingTimer() {
        Evidence evidence = new Evidence(new AppState());
        evidence.applyTrustedSnapshot(Set.of(1), false, 1_000);
        schedule(evidence);
        evidence.invalidateSnapshot();
        assertTrue(evidence.applyTrustedSnapshot(Set.of(), false, 1_100));
        timers.remove().run();
        assertTrue(queries.isEmpty());
        schedule(evidence);
        assertTrue(timers.isEmpty());
    }

    @Test
    public void obsoleteCallbackCannotConsumeReplacementTimer() {
        AppState state = new AppState();
        Evidence old = new Evidence(state);
        Evidence replacement = new Evidence(state);
        List<Evidence> live = new ArrayList<>(List.of(old));
        old.applyTrustedSnapshot(Set.of(1), false, 1_000);
        old.scheduleRecheck(this::post, () -> live.contains(old), () -> queries.add(old));
        live.set(0, replacement);
        replacement.applyTrustedSnapshot(Set.of(1), false, 1_100);
        schedule(replacement);
        timers.remove().run();
        assertTrue(queries.isEmpty());
        schedule(replacement);
        assertEquals(1, timers.size());
        timers.remove().run();
        assertEquals(List.of(replacement), queries);
    }

    @Test
    public void rejectedPostAndRevocationLeaveSlotFreeForNextEvent() {
        Evidence evidence = new Evidence(new AppState());
        evidence.applyTrustedSnapshot(Set.of(1), false, 1_000);
        evidence.scheduleRecheck((task, delay) -> false, () -> true, () -> queries.add(evidence));
        schedule(evidence);
        allowed = false;
        timers.remove().run();
        assertTrue(queries.isEmpty());
        allowed = true;
        schedule(evidence);
        timers.remove().run();
        assertEquals(List.of(evidence), queries);
    }

    @Test
    public void reloadRechecksPendingStopOnceAfterLiveSnapshot() {
        AppState state = new AppState();
        Evidence old = new Evidence(state);
        old.applyTrustedSnapshot(Set.of(1), false, 1_000);
        assertTrue(old.applyTrustedSnapshot(Set.of(), false, 1_100));
        old.scheduleStop(this::post, old.playbackGeneration(), 250, () -> true, () -> allowed,
                () -> queries.add(old));
        timers.clear();
        AppState restored = new AppState();
        restored.restoreState(state.saveState());
        Evidence current = new Evidence(restored);
        assertFalse(current.canRelease());
        assertFalse(current.snapshot().retainsExemption(1_200, 750));
        assertFalse(current.applyUnknown(1_200, 0, current.unknownAnchor(1_200)));
        assertTrue(current.applyTrustedSnapshot(Set.of(), false, 1_300));
        current.scheduleStop(this::post, current.playbackGeneration(), 250, () -> true, () -> allowed,
                () -> queries.add(current));
        assertFalse(current.applyTrustedSnapshot(Set.of(), false, 1_450));
        assertFalse(current.canRelease());
        timers.remove().run();
        assertTrue(current.canRelease());
        assertEquals(List.of(current), queries);
        state.restoreState(restored.saveState());
        assertFalse(state.hasRestoredAudioStop());
    }

    @Test
    public void watchdogPublishesOneFreshExpiryAndStopsRetryingUntilNewPlayback() {
        AppState state = new AppState();
        Evidence evidence = new Evidence(state);
        evidence.applyTrustedSnapshot(Set.of(1), false, 1_000);
        assertFalse(evidence.applyUnknown(30_999, 0, evidence.unknownAnchor(30_999)));
        assertFalse(evidence.canRelease());
        schedule(evidence);
        assertTrue(evidence.applyUnknown(31_000, 0, evidence.unknownAnchor(31_000)));
        assertTrue(evidence.canRelease());
        assertFalse(state.isAudio());
        assertTrue(evidence.snapshot().unknownExpired());
        assertFalse(evidence.snapshot().hasEvidence());
        assertTrue(AudioPlaybackEvidencePolicy.snapshotFresh(evidence.snapshot().snapshotAt(), 31_001, 750));
        timers.remove().run();
        assertTrue(queries.isEmpty());
        assertFalse(evidence.applyUnknown(33_000, 0, evidence.unknownAnchor(33_000)));
        assertEquals(31_000L, evidence.snapshot().snapshotAt());
        schedule(evidence);
        assertTrue(timers.isEmpty());
        evidence.playerEvent(AudioHandler.PLAYER_STATE_STARTED, 2, 34_000);
        assertFalse(evidence.applyUnknown(34_100, 0, evidence.unknownAnchor(34_100)));
        evidence.applyTrustedSnapshot(Set.of(2), false, 34_200);
        schedule(evidence);
        assertEquals(1, timers.size());
    }

    @Test
    public void onlyLastPlayerOrSessionEndingStartsCountdown() {
        Evidence evidence = new Evidence(new AppState());
        assertFalse(evidence.applyTrustedSnapshot(Set.of(), false, 1_000));
        assertFalse(evidence.applyTrustedSnapshot(Set.of(1, 2), false, 1_010));
        assertFalse(evidence.applyTrustedSnapshot(Set.of(2), false, 1_020));
        assertFalse(evidence.applyTrustedSnapshot(Set.of(), true, 1_030));
        assertTrue(evidence.applyTrustedSnapshot(Set.of(), false, 1_040));
        assertFalse(evidence.applyTrustedSnapshot(Set.of(), false, 1_050));
    }

    @Test
    public void emptyTrackGapWaitsForCandidateAndDoesNotConsumeStop() {
        Evidence evidence = new Evidence(new AppState());
        evidence.applyTrustedSnapshot(Set.of(1), false, 1_000);
        evidence.playerEvent(AudioHandler.PLAYER_STATE_STARTED, 2, 1_100);
        assertFalse(evidence.applyTrustedSnapshot(Set.of(), false, 1_200));
        schedule(evidence);
        timers.remove().run();
        assertEquals(List.of(evidence), queries);
        assertFalse(evidence.applyTrustedSnapshot(Set.of(), false, 3_099));
        assertTrue(evidence.applyTrustedSnapshot(Set.of(), false, 3_100));
        assertFalse(evidence.applyTrustedSnapshot(Set.of(), false, 3_350));
        evidence.playerEvent(AudioHandler.PLAYER_STATE_STARTED, 3, 4_000);
        assertFalse(evidence.applyTrustedSnapshot(Set.of(), false, 6_000));
    }

    @Test
    public void stopThenReleaseKeepsOneDeadlineAndNextStopUsesUpdatedDelay() {
        AppState state = new AppState();
        Evidence evidence = new Evidence(state);
        List<Long> delays = new ArrayList<>();
        List<Long> attempts = new ArrayList<>();
        for (long delay : new long[]{5_000L, 0L, 60_000L}) {
            long now = 1_000L + 100_000L * attempts.size();
            evidence.playerEvent(AudioHandler.PLAYER_STATE_STARTED, 1, now);
            evidence.applyTrustedSnapshot(Set.of(1), false, now);
            evidence.playerEvent(AudioHandler.PLAYER_STATE_STOPPED, 1, now + 10);
            assertTrue(evidence.applyTrustedSnapshot(Set.of(), false, now + 10));
            long expectedPlaybackGeneration = evidence.playbackGeneration();
            Runnable freezerWorker = () -> evidence.scheduleStop((task, ms) -> {
                delays.add(ms);
                return timers.add(task);
            }, expectedPlaybackGeneration, delay, () -> true, () -> allowed,
                    () -> attempts.add(delay));
            evidence.playerEvent(AudioHandler.PLAYER_STATE_RELEASED, 1, now + 20);
            freezerWorker.run();
            assertFalse(evidence.applyTrustedSnapshot(Set.of(), false, now + 20));
            assertEquals(delays.size() - 1, attempts.size());
            timers.remove().run();
            assertEquals(delays, attempts);
        }
        assertEquals(List.of(5_000L, 0L, 60_000L), delays);
    }

    @Test
    public void pauseFollowedByResumeOrReplacementDoesNotFreezeOldPlayback() {
        AppState state = new AppState();
        Evidence evidence = new Evidence(state);
        evidence.applyTrustedSnapshot(Set.of(1), false, 1_000);
        evidence.playerEvent(AudioHandler.PLAYER_STATE_PAUSED, 1, 1_100);
        assertTrue(evidence.applyTrustedSnapshot(Set.of(), false, 1_100));
        evidence.scheduleStop(this::post, evidence.playbackGeneration(), 250, () -> true,
                () -> allowed, () -> queries.add(evidence));
        evidence.playerEvent(AudioHandler.PLAYER_STATE_STARTED, 2, 1_150);
        assertFalse(evidence.applyTrustedSnapshot(Set.of(2), false, 1_200));
        timers.remove().run();
        assertTrue(queries.isEmpty());
        evidence.playerEvent(AudioHandler.PLAYER_STATE_IDLE, 2, 1_400);
        assertTrue(evidence.applyTrustedSnapshot(Set.of(), false, 1_400));
        List<AppState> live = new ArrayList<>(List.of(state));
        evidence.scheduleStop(this::post, evidence.playbackGeneration(), 250,
                () -> live.get(0) == state, () -> allowed, () -> queries.add(evidence));
        live.set(0, new AppState());
        timers.remove().run();
        assertTrue(queries.isEmpty());
    }

    @Test
    public void playbackEventBeforeDelayedQueryInvalidatesExpiredStopTask() {
        AppState state = new AppState();
        Evidence evidence = new Evidence(state);
        evidence.applyTrustedSnapshot(Set.of(1), false, 1_000);
        assertTrue(evidence.applyTrustedSnapshot(Set.of(), false, 1_100));
        List<String> actions = new ArrayList<>();
        long expectedPlaybackGeneration = evidence.playbackGeneration();
        evidence.scheduleStop(this::post, expectedPlaybackGeneration, 250, () -> true, () -> allowed,
                () -> actions.add("freeze"));

        // The old stop deadline passes while the system snapshot query is still pending.
        evidence.playerEvent(AudioHandler.PLAYER_STATE_STARTED, 2, 1_200);
        evidence.playerEvent(AudioHandler.PLAYER_STATE_RELEASED, 2, 1_300);
        timers.remove().run();
        assertTrue(actions.isEmpty());

        // The later trusted query confirms playback and the stale stop remains canceled.
        assertFalse(evidence.applyTrustedSnapshot(Set.of(2), false, 1_500));
        assertTrue(actions.isEmpty());
    }

    @Test
    public void startBeforeFreezerWorkerRunsCancelsConfirmedStopWhileQueryIsPending() {
        AppState state = new AppState();
        Evidence evidence = new Evidence(state);
        evidence.playerEvent(AudioHandler.PLAYER_STATE_STARTED, 1, 1_000);
        assertFalse(evidence.applyTrustedSnapshot(Set.of(1), false, 1_000));
        evidence.playerEvent(AudioHandler.PLAYER_STATE_STOPPED, 1, 1_100);
        assertTrue(evidence.applyTrustedSnapshot(Set.of(), false, 1_100));

        long expectedPlaybackGeneration = evidence.playbackGeneration();
        List<String> actions = new ArrayList<>();
        Runnable freezerWorker = () -> evidence.scheduleStop(this::post, expectedPlaybackGeneration,
                250, () -> true, () -> allowed, () -> actions.add("freeze"));

        // The confirmed-stop task waits in the freezer queue while a new playback starts.
        evidence.playerEvent(AudioHandler.PLAYER_STATE_STARTED, 2, 1_200);
        freezerWorker.run();

        // Let its freeze delay elapse without completing the trusted system query.
        assertFalse(state.isAudio());
        while (!timers.isEmpty())
            timers.remove().run();
        assertTrue(actions.isEmpty());

        assertFalse(evidence.applyTrustedSnapshot(Set.of(2), false, 1_500));
        assertTrue(state.isAudio());
    }

    @Test
    public void shortRestartResolvedEmptyAfterDeadlineStillFreezesOnce() {
        Evidence evidence = new Evidence(new AppState());
        evidence.applyTrustedSnapshot(Set.of(1), false, 1_000);
        assertTrue(evidence.applyTrustedSnapshot(Set.of(), false, 1_100));
        evidence.scheduleStop(this::post, evidence.playbackGeneration(), 250, () -> true,
                () -> true, () -> queries.add(evidence));
        evidence.playerEvent(AudioHandler.PLAYER_STATE_STARTED, 2, 1_200);
        evidence.playerEvent(AudioHandler.PLAYER_STATE_RELEASED, 2, 1_300);
        timers.remove().run();
        assertTrue(queries.isEmpty());
        assertTrue(evidence.applyTrustedSnapshot(Set.of(), false, 1_500));
        assertFalse(evidence.applyTrustedSnapshot(Set.of(), false, 1_600));
    }

    @Test
    public void foregroundCancelsStopButRevokedPlaybackCannotSuppressFinalCheck() {
        AppState state = new AppState();
        Evidence evidence = new Evidence(state);
        evidence.applyTrustedSnapshot(Set.of(), true, 1_000);
        assertTrue(evidence.applyTrustedSnapshot(Set.of(), false, 1_050));
        evidence.scheduleStop(this::post, evidence.playbackGeneration(), 250, () -> true,
                () -> allowed, () -> queries.add(evidence));
        state.addActivity(null);
        timers.remove().run();
        assertTrue(queries.isEmpty());
        state.removeActivity(null);
        evidence.applyTrustedSnapshot(Set.of(), true, 1_400);
        assertTrue(evidence.applyTrustedSnapshot(Set.of(), false, 1_500));
        evidence.scheduleStop(this::post, evidence.playbackGeneration(), 250, () -> true,
                () -> allowed, () -> queries.add(evidence));
        allowed = false;
        evidence.applyTrustedSnapshot(Set.of(1), false, 1_600);
        timers.remove().run();
        assertEquals(List.of(evidence), queries);
    }
}
