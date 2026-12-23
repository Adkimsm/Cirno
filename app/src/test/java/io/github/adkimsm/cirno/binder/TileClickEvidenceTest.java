package io.github.adkimsm.cirno.binder;

import static org.junit.Assert.*;
import org.junit.Test;

public class TileClickEvidenceTest {
    private final TileClickEvidence table = new TileClickEvidence();
    private final Object nonce = new Object(), dialog = new Object(), manager = new Object();
    private final InteractionSessions.Session owner = session(40);
    private static InteractionSessions.Session session(int pid) {
        return new InteractionSessions.Session(new Object(), new InteractionSessions.Host(InteractionHost.SYSTEM_UI,
                1000, pid, new Object(), 1, new Object()), 1, () -> {});
    }
    private void record() { assertTrue(table.record(nonce, owner, dialog, manager, "app", "app.Tile", 0, null, 100)); }

    @Test public void candidateNeedsCallerAndDialogAndSuccessfulConfirmation() {
        record();
        assertNull(table.take(nonce, owner, dialog, manager, 100));
        assertNull(table.candidate(nonce, 1001, 40, dialog, 100));
        assertNull(table.candidate(nonce, 1000, 41, dialog, 100));
        assertNull(table.candidate(nonce, 1000, 40, new Object(), 100));
        var candidate = table.candidate(nonce, 1000, 40, dialog, 100);
        assertNotNull(candidate);
        assertFalse(table.confirm(candidate, new Object(), null, 100));
        assertTrue(table.confirm(candidate, new Object(), new Object(), 100));
        assertFalse(table.confirm(candidate, new Object(), new Object(), 100));
        assertSame(candidate, table.take(nonce, owner, dialog, manager, 100));
        assertNull(table.take(nonce, owner, dialog, manager, 100));
    }

    @Test public void wrongSessionOrManagerCannotStealEvidence() {
        record();
        var candidate = table.candidate(nonce, 1000, 40, dialog, 100);
        table.confirm(candidate, new Object(), new Object(), 100);
        assertNull(table.take(nonce, session(40), dialog, manager, 100));
        assertNull(table.take(nonce, owner, dialog, new Object(), 100));
        assertSame(candidate, table.take(nonce, owner, dialog, manager, 100));
    }

    @Test public void newClickReplacesEvidenceForSameDialogAndOldCallbackCannotConfirm() {
        record();
        var old = table.candidate(nonce, 1000, 40, dialog, 100);
        var next = new Object();
        assertTrue(table.record(next, owner, dialog, manager, "app", "app.Tile", 0, null, 101));
        assertFalse(table.confirm(old, new Object(), new Object(), 101));
        assertNull(table.candidate(nonce, 1000, 40, dialog, 101));
        assertNotNull(table.candidate(next, 1000, 40, dialog, 101));
    }

    @Test public void expirySessionDeathAndStopRevokeEvidence() {
        record();
        assertNull(table.candidate(nonce, 1000, 40, dialog, 100 + TileClickEvidence.TTL_MS));
        record();
        table.invalidate(owner);
        assertNull(table.candidate(nonce, 1000, 40, dialog, 100));
        record();
        table.clear();
        assertNull(table.candidate(nonce, 1000, 40, dialog, 100));
    }

    @Test public void capacityRejectsWithoutEvictingInFlightEvidence() {
        for (int i = 0; i < InteractionOperations.HOST_CAPACITY; i++)
            assertTrue(table.record(i == 0 ? nonce : new Object(), owner, i == 0 ? dialog : new Object(),
                    manager, "app", "app.Tile", 0, null, 100));
        assertFalse(table.record(new Object(), owner, new Object(), manager, "app", "app.Tile", 0, null, 100));
        assertNotNull(table.candidate(nonce, 1000, 40, dialog, 100));
    }

    @Test public void consumedProofIsRevokedByNewClickWindowRemovalAndSessionDeath() {
        record();
        var proof = table.candidate(nonce, 1000, 40, dialog, 100);
        table.confirm(proof, new Object(), new Object(), 100);
        assertSame(proof, table.take(nonce, owner, dialog, manager, 100));
        assertTrue(proof.valid);
        assertTrue(table.record(new Object(), owner, dialog, manager, "app", "app.Tile", 0, null, 101));
        assertFalse(proof.valid);
        var nextNonce = new Object();
        assertTrue(table.record(nextNonce, owner, dialog, manager, "app", "app.Tile", 0, null, 102));
        var next = table.candidate(nextNonce, 1000, 40, dialog, 102);
        table.confirm(next, new Object(), new Object(), 102);
        table.take(nextNonce, owner, dialog, manager, 102);
        table.removeDialog(dialog);
        assertFalse(next.valid);
        record();
        var last = table.candidate(nonce, 1000, 40, dialog, 100);
        table.confirm(last, new Object(), new Object(), 100);
        table.take(nonce, owner, dialog, manager, 100);
        table.invalidate(owner);
        assertFalse(last.valid);
    }
}
