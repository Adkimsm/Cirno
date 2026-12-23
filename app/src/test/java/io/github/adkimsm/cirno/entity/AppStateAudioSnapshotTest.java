package io.github.adkimsm.cirno.entity;

import org.junit.Test;

import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class AppStateAudioSnapshotTest {
    @Test
    public void reloadCarriesOnlyAnOutstandingStopAndNeverPlaybackOrPlayerIds() {
        AppState old = new AppState();
        old.replaceAudioSnapshot(Set.of(12), true);
        AppState restored = new AppState();
        restored.restoreState(old.saveState());
        assertFalse(restored.isAudio());
        assertFalse(restored.replaceAudioSnapshot(Set.of(), false));
        assertFalse(restored.hasRestoredAudioStop());
        old.replaceAudioSnapshot(Set.of(), false);
        old.setAudioStopPending(true);
        assertTrue(old.hasAudioStop());
        restored.restoreState(old.saveState());
        assertTrue(restored.hasRestoredAudioStop());
        assertTrue(restored.hasAudioStop());
        assertFalse(restored.isAudio());
        restored.replaceAudioSnapshot(Set.of(), true);
        assertFalse(restored.hasRestoredAudioStop());
        assertFalse(restored.hasAudioStop());
    }

    @Test
    public void audioDelayCannotShortenAnOutstandingTemporaryThaw() {
        AppState state = new AppState();
        state.setTemporaryFreezeUntil(61_000L);
        assertTrue(state.hasLaterTemporaryFreeze(1_000L, 5_000L));
        assertTrue(state.hasLaterTemporaryFreeze(60_999L, 0L));
        assertFalse(state.hasLaterTemporaryFreeze(61_000L, 0L));
        assertFalse(state.hasLaterTemporaryFreeze(60_000L, 5_000L));
        state.setTemporaryFreezeUntil(0);
        assertFalse(state.hasLaterTemporaryFreeze(1_000L, 0));
    }

    @Test
    public void snapshotReplacesRatherThanAccumulatesPlayerIds() {
        AppState state = new AppState();
        assertTrue(state.replaceAudioSnapshot(Set.of(1, 2), true));
        assertTrue(state.isAudio());
        assertTrue(state.replaceAudioSnapshot(Set.of(2), true));
        assertTrue(state.isAudio());
        assertFalse(state.replaceAudioSnapshot(Set.of(2), true));
        assertTrue(state.replaceAudioSnapshot(Set.of(), false));
        assertFalse(state.isAudio());
    }

    @Test
    public void sessionCanStartAndStopWithoutPlayerIds() {
        AppState state = new AppState();
        assertTrue(state.replaceAudioSnapshot(Set.of(), true));
        assertTrue(state.isAudio());
        assertFalse(state.replaceAudioSnapshot(Set.of(), true));
        assertTrue(state.replaceAudioSnapshot(Set.of(), false));
        assertFalse(state.isAudio());
    }

    @Test
    public void stopDeadlineIsRestoredAndClearedOnlyByItsOwnLifecycle() {
        AppState state = new AppState();
        state.setAudioStopPending(true);
        state.setAudioStopDeadline(6_000L);
        assertTrue(state.hasAudioStopDeadline());
        assertTrue(state.getAudioStopDeadline() == 6_000L);

        AppState restored = new AppState();
        restored.restoreState(state.saveState());
        assertTrue(restored.hasRestoredAudioStop());
        assertTrue(restored.getAudioStopDeadline() == 6_000L);

        restored.replaceAudioSnapshot(Set.of(1), true);
        assertFalse(restored.hasAudioStop());
        assertFalse(restored.hasAudioStopDeadline());
        assertEquals(0L, restored.getAudioStopDeadline());
    }

    @Test
    public void unknownDeadlineCannotBeBypassedByFreshActiveSnapshot() {
        AudioEvidenceSnapshot unknown = new AudioEvidenceSnapshot(true, true, true, false,
                false, false, 0, 1_000, 1_200, 7, new AppState());
        assertTrue(unknown.retainsExemption(30_999, 750));
        assertFalse(unknown.retainsExemption(31_000, 750));

        AudioEvidenceSnapshot active = new AudioEvidenceSnapshot(true, true, false, false,
                false, false, 0, 0, 1_000, 7, new AppState());
        assertTrue(active.retainsExemption(1_750, 750));
        assertTrue(active.retainsExemption(1_751, 750));
        assertFalse(active.retainsExemption(31_000, 750));
    }

    @Test
    public void snapshotFreshnessIsNotExtendedByRepeatedUnknownResults() {
        AudioEvidenceSnapshot snapshot = new AudioEvidenceSnapshot(false, true, true, false,
                false, false, 0, 1_000, 5_000, 7, new AppState());
        assertFalse(snapshot.retainsExemption(31_000, 750));
        AudioEvidenceSnapshot noHistory = new AudioEvidenceSnapshot(false, false, true, false,
                false, false, 0, 0, 5_000, 7, new AppState());
        assertFalse(noHistory.retainsExemption(5_100, 750));
    }
}
