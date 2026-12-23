package io.github.adkimsm.cirno.entity;

import org.junit.Test;

import java.util.Map;
import java.util.Set;

import static org.junit.Assert.*;

public class AppStateLocationSnapshotTest {
    @Test public void oldSavedBooleanCannotRestoreLocationExemption() {
        AppState state = new AppState();
        state.restoreState(Map.of("location", true));
        assertFalse(state.isLocation());
        assertFalse(state.saveState().containsKey("location"));
        assertFalse(state.saveState().containsKey("locationListeners"));
    }

    @Test public void onlyPublishedSnapshotControlsCompatibilityBoolean() {
        AppState state = new AppState();
        state.replaceLocationSnapshot(Set.of(), true);
        assertTrue(state.isLocation());
        state.replaceLocationSnapshot(Set.of(), false);
        assertFalse(state.isLocation());
    }

    @Test public void snapshotRequiresSameStateEpochAndUnexpiredEvidence() {
        AppState state = new AppState();
        var snapshot = new LocationEvidenceSnapshot(state, 7, 1, true, 1500);
        assertTrue(snapshot.matches(state, 7, 1499));
        assertFalse(snapshot.matches(state, 7, 1500));
        assertFalse(snapshot.matches(new AppState(), 7, 100));
        assertFalse(snapshot.matches(state, 8, 100));
        assertFalse(LocationEvidenceSnapshot.inactive().matches(state, 7, 100));
    }
}
