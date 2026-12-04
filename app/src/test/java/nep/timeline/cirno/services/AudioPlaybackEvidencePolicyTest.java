package nep.timeline.cirno.services;

import org.junit.Test;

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
}
