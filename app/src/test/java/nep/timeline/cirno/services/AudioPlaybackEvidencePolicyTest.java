package nep.timeline.cirno.services;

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
}
