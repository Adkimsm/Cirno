package io.github.adkimsm.cirno.services;

import org.junit.Test;

import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class AudioPlaybackEvidencePolicyTest {
    @Test
    public void startedPlayerHasOnlyTheConfiguredTransitionGrace() {
        long startedAt = 10_000L;
        assertTrue(AudioPlaybackEvidencePolicy.retainExemption(false, startedAt, 0,
                startedAt + 2_000L));
        assertFalse(AudioPlaybackEvidencePolicy.retainExemption(false, startedAt, 0,
                startedAt + 2_001L));
    }

    @Test
    public void unknownEvidenceHasOneNonRenewingWindow() {
        long unknownAt = 20_000L;
        assertTrue(AudioPlaybackEvidencePolicy.retainExemption(false, 0, unknownAt,
                unknownAt + 29_999L));
        assertFalse(AudioPlaybackEvidencePolicy.retainExemption(false, 0, unknownAt,
                unknownAt + 30_000L));
        assertTrue(AudioPlaybackEvidencePolicy.unknownExpired(unknownAt,
                unknownAt + 30_000L));
    }

    @Test
    public void freshTrustedActivityHasNoTimeoutHere() {
        assertTrue(AudioPlaybackEvidencePolicy.retainExemption(true, 0, 0,
                Long.MAX_VALUE));
        assertFalse(AudioPlaybackEvidencePolicy.retainExemption(false, 0, 0, 1_000L));
    }

    @Test
    public void snapshotsMustBeFreshAndFromMonotonicTime() {
        assertTrue(AudioPlaybackEvidencePolicy.snapshotFresh(1_000L, 1_750L, 750L));
        assertFalse(AudioPlaybackEvidencePolicy.snapshotFresh(1_000L, 1_751L, 750L));
        assertFalse(AudioPlaybackEvidencePolicy.snapshotFresh(1_000L, 999L, 750L));
        assertFalse(AudioPlaybackEvidencePolicy.snapshotFresh(0L, 1_000L, 750L));
    }

    @Test
    public void unavailableSessionSnapshotIsNotNegativeEvidence() {
        assertTrue(AudioPlaybackEvidencePolicy.shouldWaitForMediaSession(false, false, false));
        assertFalse(AudioPlaybackEvidencePolicy.shouldWaitForMediaSession(true, false, false));
        assertFalse(AudioPlaybackEvidencePolicy.shouldWaitForMediaSession(false, true, false));
        assertFalse(AudioPlaybackEvidencePolicy.shouldWaitForMediaSession(false, false, true));
    }

    @Test
    public void restoreSelectsOnlyTrackedPendingOrCurrentlyPlayingRecords() {
        Set<Integer> playerUids = Set.of(10_001);
        Map<Integer, Set<String>> sessions = Map.of(0, Set.of("media.session"));

        assertTrue(AudioPlaybackEvidencePolicy.isRestoreCandidate(10_002, 0, "tracked",
                true, false, Set.of(), Map.of()));
        assertTrue(AudioPlaybackEvidencePolicy.isRestoreCandidate(10_003, 0, "pending",
                false, true, Set.of(), Map.of()));
        assertTrue(AudioPlaybackEvidencePolicy.isRestoreCandidate(10_001, 0, "player",
                false, false, playerUids, sessions));
        assertTrue(AudioPlaybackEvidencePolicy.isRestoreCandidate(10_004, 0, "media.session",
                false, false, playerUids, sessions));
        assertFalse(AudioPlaybackEvidencePolicy.isRestoreCandidate(10_005, 0, "idle",
                false, false, playerUids, sessions));
    }

    @Test
    public void hundredsOfIdleRecordsDoNotCrowdOutLatePlayersOrOtherUsers() {
        Set<Integer> players = Set.of(10_500);
        Map<Integer, Set<String>> sessions = Map.of(10, Set.of("music"));
        int selected = 0;
        for (int i = 0; i <= 500; i++) {
            if (AudioPlaybackEvidencePolicy.isRestoreCandidate(10_000 + i, 0, "music",
                    false, false, players, sessions))
                selected++;
        }
        assertEquals(1, selected);
        assertTrue(AudioPlaybackEvidencePolicy.isRestoreCandidate(1_010_000, 10, "music",
                false, false, players, sessions));
    }

    @Test
    public void evidenceDecisionTableFollowsAttributionThenPositiveThenCompleteness() {
        // Attribution failure cannot be overridden by any other positive source.
        assertEquals(AudioPlaybackEvidencePolicy.Decision.UNKNOWN,
                AudioPlaybackEvidencePolicy.decide(false, true, false, true, false, true, true));
        // Any trusted player or same-user/same-package PLAYING session establishes ACTIVE.
        assertEquals(AudioPlaybackEvidencePolicy.Decision.ACTIVE,
                AudioPlaybackEvidencePolicy.decide(true, true, true, false, true, false, true));
        assertEquals(AudioPlaybackEvidencePolicy.Decision.ACTIVE,
                AudioPlaybackEvidencePolicy.decide(true, false, true, true, false, false, true));
        // Unknown route / transitioning / incomplete session without positive is UNKNOWN.
        assertEquals(AudioPlaybackEvidencePolicy.Decision.UNKNOWN,
                AudioPlaybackEvidencePolicy.decide(true, false, true, false, false, true, true));
        assertEquals(AudioPlaybackEvidencePolicy.Decision.UNKNOWN,
                AudioPlaybackEvidencePolicy.decide(true, false, false, false, true, true, true));
        assertEquals(AudioPlaybackEvidencePolicy.Decision.UNKNOWN,
                AudioPlaybackEvidencePolicy.decide(true, false, false, false, false, false, true));
        // Only all relevant sources trusted and stopped is INACTIVE.
        assertEquals(AudioPlaybackEvidencePolicy.Decision.INACTIVE,
                AudioPlaybackEvidencePolicy.decide(true, false, false, false, false, true, true));
        assertEquals(AudioPlaybackEvidencePolicy.Decision.UNKNOWN,
                AudioPlaybackEvidencePolicy.decide(true, false, false, false, false, true, false));
    }

    @Test
    public void stableSourceRecheckAndFreezeDeferralRequireExplicitProof() {
        assertTrue(AudioPlaybackEvidencePolicy.needsRecheck(false, true, false, 0, 0, false));
        assertFalse(AudioPlaybackEvidencePolicy.needsRecheck(true, true, false, 0, 0, false));
        assertTrue(AudioPlaybackEvidencePolicy.needsRecheck(true, true, true, 0, 0, false));
        assertTrue(AudioPlaybackEvidencePolicy.needsRecheck(true, false, false, 1_000, 0, false));
        assertTrue(AudioPlaybackEvidencePolicy.needsRecheck(true, false, false, 0, 1_000, false));
        assertFalse(AudioPlaybackEvidencePolicy.needsRecheck(true, true, false, 0, 0, true));

        assertFalse(AudioPlaybackEvidencePolicy.deferEligible(false, true, true, true, true,
                false, false, false));
        assertTrue(AudioPlaybackEvidencePolicy.deferEligible(true, true, true, true, true,
                false, false, false));
        assertFalse(AudioPlaybackEvidencePolicy.deferEligible(true, true, true, true, true,
                true, false, false));
        assertFalse(AudioPlaybackEvidencePolicy.deferEligible(true, true, true, true, true,
                false, true, false));
        assertFalse(AudioPlaybackEvidencePolicy.deferEligible(true, true, true, true, true,
                false, false, true));
    }

    @Test
    public void conflictProbeIsNarrowAndWeakMusicSignalNeverAuthorizes() {
        assertFalse(AudioPlaybackEvidencePolicy.needsConflictProbe(true, true, false, true));
        assertFalse(AudioPlaybackEvidencePolicy.needsConflictProbe(false, true, true, true));
        assertTrue(AudioPlaybackEvidencePolicy.needsConflictProbe(true, true, true, true));
        assertTrue(AudioPlaybackEvidencePolicy.isConfirmableMusicUsage(
                android.media.AudioAttributes.USAGE_MEDIA,
                android.media.AudioAttributes.CONTENT_TYPE_MUSIC));
        assertFalse(AudioPlaybackEvidencePolicy.isConfirmableMusicUsage(
                android.media.AudioAttributes.USAGE_NOTIFICATION,
                android.media.AudioAttributes.CONTENT_TYPE_MUSIC));
        assertFalse(AudioPlaybackEvidencePolicy.isConfirmableMusicUsage(
                android.media.AudioAttributes.USAGE_MEDIA,
                android.media.AudioAttributes.CONTENT_TYPE_SPEECH));
        assertTrue(AudioPlaybackEvidencePolicy.shouldReadRemoteMusic(false));
        assertFalse(AudioPlaybackEvidencePolicy.shouldReadRemoteMusic(true));
        assertTrue(AudioPlaybackEvidencePolicy.weakProbeRequiresReview(false, true));
        assertTrue(AudioPlaybackEvidencePolicy.weakProbeRequiresReview(true, false));
        assertFalse(AudioPlaybackEvidencePolicy.weakProbeRequiresReview(false, false));
    }

    @Test
    public void elapsedAndUptimeDeadlinesAreSeparated() {
        assertEquals(0L, AudioPlaybackEvidencePolicy.stopRemainingMs(6_000, 6_000, 5_000));
        assertEquals(4_200L, AudioPlaybackEvidencePolicy.stopRemainingMs(6_000, 1_800, 5_000));
        assertEquals(5_000L, AudioPlaybackEvidencePolicy.stopRemainingMs(0, 1_800, 5_000));
        assertTrue(AudioPlaybackEvidencePolicy.stopDeadlineReached(6_000, 6_000));
        assertFalse(AudioPlaybackEvidencePolicy.stopDeadlineReached(6_000, 5_999));
        assertTrue(AudioPlaybackEvidencePolicy.deferDeadlineReached(302_500, 302_500));
        assertFalse(AudioPlaybackEvidencePolicy.deferDeadlineReached(302_500, 302_499));
    }
}
