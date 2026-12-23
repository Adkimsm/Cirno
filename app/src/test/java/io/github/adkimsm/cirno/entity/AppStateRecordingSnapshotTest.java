package io.github.adkimsm.cirno.entity;

import org.junit.Test;
import java.util.Map;
import java.util.Set;
import java.util.List;
import static org.junit.Assert.*;

public class AppStateRecordingSnapshotTest {
    @Test public void oldSavedIdsAndBooleanCannotRestoreRecording() {
        AppState state = new AppState();
        state.restoreState(Map.of("recording", true, "recordingIds", List.of(1, 2)));
        assertFalse(state.isRecording());
        assertFalse(state.saveState().containsKey("recording"));
        assertFalse(state.saveState().containsKey("recordingIds"));
    }

    @Test public void snapshotReplacesRatherThanAccumulates() {
        AppState state = new AppState();
        state.replaceRecordingSnapshot(Set.of(1, 2), true);
        assertTrue(state.isRecording());
        state.replaceRecordingSnapshot(Set.of(), false);
        assertFalse(state.isRecording());
    }

    @Test public void exemptionRequiresSameStateEpochAndUnexpiredEvidence() {
        AppState state = new AppState();
        var snapshot = new RecordingEvidenceSnapshot(state, 7, 1, 5000);
        assertTrue(snapshot.matches(state, 7, 4999));
        assertFalse(snapshot.matches(state, 7, 5000));
        assertFalse(snapshot.matches(new AppState(), 7, 100));
        assertFalse(snapshot.matches(state, 8, 100));
        assertFalse(RecordingEvidenceSnapshot.inactive().matches(state, 7, 100));
    }
}
