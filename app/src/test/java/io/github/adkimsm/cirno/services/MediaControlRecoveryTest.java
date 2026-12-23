package io.github.adkimsm.cirno.services;

import org.junit.Test;

import static org.junit.Assert.*;

public class MediaControlRecoveryTest {
    private final Object record = new String("record");
    private final Object state = new String("state");

    private boolean matches(long epoch, long now, Object currentRecord, Object currentState,
            int currentPid, int currentUid) {
        return MediaControlRecovery.matches(7, epoch, 3000, now, record, currentRecord,
                state, currentState, 123, currentPid, 1010042, currentUid);
    }

    @Test public void onlyLiveExactOwnerWithinOriginalWindowCanRecover() {
        assertTrue(matches(7, 2999, record, state, 123, 1010042));
        assertFalse(matches(7, 3000, record, state, 123, 1010042));
        assertFalse(matches(7, 9000, record, state, 123, 1010042));
    }

    @Test public void reloadResetAndEqualButReplacedObjectsAreRejected() {
        assertFalse(matches(8, 1, record, state, 123, 1010042));
        assertFalse(matches(7, 1, new String("record"), state, 123, 1010042));
        assertFalse(matches(7, 1, record, new String("state"), 123, 1010042));
        assertFalse(matches(7, 1, null, state, 123, 1010042));
    }

    @Test public void deathPidReuseAndCrossUserUidAreRejected() {
        assertFalse(matches(7, 1, record, state, 0, 1010042));
        assertFalse(matches(7, 1, record, state, 124, 1010042));
        assertFalse(matches(7, 1, record, state, 123, 10042));
    }
}
