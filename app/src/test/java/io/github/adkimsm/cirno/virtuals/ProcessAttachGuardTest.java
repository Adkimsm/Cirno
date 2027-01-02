package io.github.adkimsm.cirno.virtuals;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class ProcessAttachGuardTest {
    @Test
    public void defersFreezeWhilePendingStartOrThreadUnattachedWithinGraceWindow() {
        assertTrue(ProcessRecord.isPendingAttach(true, false, 1_000L, 1_500L));
        assertTrue(ProcessRecord.isPendingAttach(false, false, 1_000L, 2_000L));
        assertTrue(ProcessRecord.isPendingAttach(true, true, 1_000L, 2_000L));
        assertTrue(ProcessRecord.isPendingAttach(false, false, 1_000L, 1_000L + ProcessRecord.PENDING_ATTACH_GRACE_MS - 1L));
    }

    @Test
    public void allowsFreezeOnceAttachedOrAfterGraceWindowExpires() {
        assertFalse(ProcessRecord.isPendingAttach(false, true, 1_000L, 1_100L));
        assertFalse(ProcessRecord.isPendingAttach(true, false, 1_000L, 1_000L + ProcessRecord.PENDING_ATTACH_GRACE_MS));
        assertFalse(ProcessRecord.isPendingAttach(false, false, 1_000L, 1_000L + ProcessRecord.PENDING_ATTACH_GRACE_MS + 500L));
    }
}
