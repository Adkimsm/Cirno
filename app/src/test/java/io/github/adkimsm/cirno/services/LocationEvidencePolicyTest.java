package io.github.adkimsm.cirno.services;

import io.github.adkimsm.cirno.entity.AppState;
import io.github.adkimsm.cirno.entity.LocationEvidenceSnapshot;
import org.junit.Test;
import static org.junit.Assert.*;

public class LocationEvidencePolicyTest {
    @Test public void unknownOnlyRetainsPreviouslyTrustedEvidenceFor1500ms() {
        AppState state = new AppState();
        var old = new LocationEvidenceSnapshot(state, 7, 1, true, Long.MAX_VALUE);
        assertEquals(1600, LocationEvidence.exemptionDeadline(old, state, 7, 0, true, 1600, 100));
        var retained = new LocationEvidenceSnapshot(state, 7, 2, true, 1600);
        assertEquals(1600, LocationEvidence.exemptionDeadline(retained, state, 7,
                Long.MAX_VALUE, true, 2000, 200));
        assertEquals(0, LocationEvidence.exemptionDeadline(retained, state, 7,
                Long.MAX_VALUE, true, 1600, 1600));
    }

    @Test public void missingRowsCannotGrantExemptionToNewStateOrEpoch() {
        AppState state = new AppState();
        var old = new LocationEvidenceSnapshot(state, 7, 1, true, 9999);
        assertEquals(0, LocationEvidence.exemptionDeadline(old, new AppState(), 7, 9999, true, 1600, 100));
        assertEquals(0, LocationEvidence.exemptionDeadline(old, state, 8, 9999, true, 1600, 100));
        assertEquals(0, LocationEvidence.exemptionDeadline(LocationEvidenceSnapshot.inactive(),
                state, 7, 9999, true, 1600, 100));
    }

    @Test public void trustworthyNewSnapshotCanRecoverAfterUnknownAndRemovalEndsImmediately() {
        AppState state = new AppState();
        var old = new LocationEvidenceSnapshot(state, 7, 1, true, 1600);
        assertEquals(9999, LocationEvidence.exemptionDeadline(old, state, 7, 9999, false,
                Long.MAX_VALUE, 2000));
        assertEquals(0, LocationEvidence.exemptionDeadline(old, state, 7, 0, false,
                Long.MAX_VALUE, 100));
    }

    @Test public void snapshotCannotOverwriteNewEventOrSurviveTimeoutOrReload() {
        assertTrue(LocationEvidence.canApplySnapshot(1, 1, 2, 2, 3, 3, true));
        assertFalse(LocationEvidence.canApplySnapshot(1, 1, 2, 2, 3, 4, true));
        assertFalse(LocationEvidence.canApplySnapshot(1, 1, 2, 3, 3, 3, true));
        assertFalse(LocationEvidence.canApplySnapshot(1, 2, 2, 2, 3, 3, true));
        assertFalse(LocationEvidence.canApplySnapshot(1, 1, 2, 2, 3, 3, false));
    }

    static class OemLocationManagerService extends com.android.server.location.LocationManagerService {}

    @Test public void localLocationManagerServiceAcceptsDirectAndOemSubclassesOnly() {
        assertTrue(LocationEvidence.isLocalLocationManagerService(
                new com.android.server.location.LocationManagerService()));
        assertTrue(LocationEvidence.isLocalLocationManagerService(new OemLocationManagerService()));
        assertFalse(LocationEvidence.isLocalLocationManagerService(new Object()));
        assertFalse(LocationEvidence.isLocalLocationManagerService(null));
    }
}
