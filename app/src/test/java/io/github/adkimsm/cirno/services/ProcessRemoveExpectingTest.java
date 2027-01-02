package io.github.adkimsm.cirno.services;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class ProcessRemoveExpectingTest {
    @Test
    public void matchesOnlyWhenExpectedSystemRecordIsNullOrSameInstance() {
        Object record = new Object();
        Object currentSystemRecord = new Object();
        Object staleSystemRecord = new Object();

        assertTrue(ProcessService.matchesExpected(record, currentSystemRecord, null, null));
        assertTrue(ProcessService.matchesExpected(record, currentSystemRecord, null, currentSystemRecord));
        assertFalse(ProcessService.matchesExpected(record, currentSystemRecord, null, staleSystemRecord));
    }

    @Test
    public void matchesExpectedProcessRecordIdentity() {
        Object current = new Object();
        Object stale = new Object();
        Object systemRecord = new Object();

        assertTrue(ProcessService.matchesExpected(current, systemRecord, current, null));
        assertFalse(ProcessService.matchesExpected(current, systemRecord, stale, null));
    }
}
