package io.github.adkimsm.cirno.services;

import org.junit.Test;
import static org.junit.Assert.*;

public class RecordingIndexTest {
    private final RecordingIndex index = new RecordingIndex();
    private final Object state = new Object(), record = new Object(), process = new Object();
    private final RecordingIndex.Owner owner = new RecordingIndex.Owner(10001, 42, record, state, process);

    private RecordingIndex.Row row(Object identity, int id, int uid, boolean active, boolean silenced) {
        return new RecordingIndex.Row(identity, id, new Object(), uid, id + 100, active, silenced, true);
    }

    @Test public void registrationAloneNeverGrantsExemption() {
        Object id = new Object();
        assertTrue(index.put(row(id, 1, owner.uid(), false, false), owner));
        assertEquals(0, index.get(id).deadline());
    }

    @Test public void unknownRiidAndWrongOwnerCannotStart() {
        Object id = new Object();
        index.client(id, owner, 0, 100);
        assertEquals(0, index.size());
        index.put(row(id, 1, owner.uid(), false, false), owner);
        index.client(id, new RecordingIndex.Owner(owner.uid(), 43, record, state, process), 0, 100);
        assertEquals(0, index.get(id).deadline());
    }

    @Test public void startGraceDoesNotRenew() {
        Object id = new Object();
        index.put(row(id, 1, owner.uid(), false, false), owner);
        index.client(id, owner, 0, 100);
        assertEquals(2100, index.get(id).deadline());
        index.client(id, owner, 0, 2000);
        assertEquals(2100, index.get(id).deadline());
    }

    @Test public void unknownEventIsNotStop() {
        Object id = new Object();
        index.configuration(row(id, 1, owner.uid(), true, false), owner, true, 100);
        index.client(id, owner, 17, 200);
        assertEquals(5100, index.get(id).deadline());
    }

    @Test public void inactiveUnconfiguredScanDoesNotSpendFirstStartGrace() {
        Object id = new Object();
        var row = new RecordingIndex.Row(id, 1, new Object(), owner.uid(), -1, false, false, false);
        index.put(row, owner);
        index.configuration(row, owner, false, 50);
        index.client(id, owner, 0, 100);
        assertEquals(2100, index.get(id).deadline());
    }

    @Test public void forgedStartCannotPromoteCachedConfigurationOnScan() {
        Object id = new Object();
        index.configuration(row(id, 1, owner.uid(), false, false), owner, true, 50);
        index.client(id, null, 0, 100);
        index.configuration(row(id, 1, owner.uid(), true, false), owner, false, 200);
        assertEquals(0, index.get(id).deadline());
    }

    @Test public void trustedActiveRefreshesOnlyFromConfiguration() {
        Object id = new Object();
        var row = row(id, 1, owner.uid(), true, false);
        index.configuration(row, owner, true, 100);
        index.client(id, owner, 0, 4000);
        assertEquals(5100, index.get(id).deadline());
        index.configuration(row, owner, false, 1000);
        assertEquals(6000, index.get(id).deadline());
    }

    @Test public void clientStartCannotPromoteCachedConfiguration() {
        Object id = new Object();
        var row = row(id, 1, owner.uid(), true, false);
        index.put(row, owner);
        index.client(id, owner, 0, 100);
        index.configuration(row, owner, false, 500);
        assertFalse(index.get(id).trusted());
        assertEquals(2100, index.get(id).deadline());
        index.configuration(row, owner, true, 600);
        assertTrue(index.get(id).trusted());
        assertEquals(5600, index.get(id).deadline());
    }

    @Test public void stopAndRepeatedStartCannotReviveCachedActive() {
        Object id = new Object();
        var row = row(id, 1, owner.uid(), true, false);
        index.configuration(row, owner, true, 100);
        index.client(id, owner, 1, 200);
        index.client(id, owner, 0, 300);
        index.configuration(row, owner, false, 400);
        assertEquals(0, index.get(id).deadline());
        index.configuration(row, owner, true, 500);
        assertEquals(5500, index.get(id).deadline());
    }

    @Test public void silencedConfigurationOverridesStartGrace() {
        Object id = new Object();
        index.put(row(id, 1, owner.uid(), true, false), owner);
        index.client(id, owner, 0, 100);
        index.configuration(row(id, 1, owner.uid(), true, true), owner, true, 200);
        index.client(id, owner, 0, 300);
        assertEquals(0, index.get(id).deadline());
    }

    @Test public void multipleRecordersAreIndependent() {
        Object first = new Object(), second = new Object();
        index.configuration(row(first, 1, owner.uid(), true, false), owner, true, 100);
        index.configuration(row(second, 2, owner.uid(), true, false), owner, true, 200);
        index.remove(first);
        assertEquals(5200, index.get(second).deadline());
        index.client(first, owner, 1, 300);
        assertEquals(5200, index.get(second).deadline());
    }

    @Test public void processRemovalDoesNotClearOtherSameUidProcess() {
        Object first = new Object(), second = new Object();
        var other = new RecordingIndex.Owner(owner.uid(), 43, record, state, new Object());
        index.configuration(row(first, 1, owner.uid(), true, false), owner, true, 100);
        index.configuration(row(second, 2, owner.uid(), true, false), other, true, 100);
        index.removeProcess(process);
        assertNull(index.get(first));
        assertNotNull(index.get(second));
    }

    @Test public void uidOnlyConfigurationDoesNotInventPidOrClientGrace() {
        Object id = new Object();
        var uidOwner = new RecordingIndex.Owner(owner.uid(), -1, record, state, null);
        index.put(row(id, -1, owner.uid(), true, false), uidOwner);
        index.client(id, uidOwner, 0, 100);
        assertEquals(0, index.get(id).deadline());
        index.configuration(row(id, -1, owner.uid(), true, false), uidOwner, true, 200);
        assertEquals(5200, index.get(id).deadline());
        index.removeProcess(process);
        assertNotNull(index.get(id));
    }

    @Test public void recordAndStateUseObjectIdentity() {
        var stale = new RecordingIndex.Owner(owner.uid(), owner.pid(), record, new Object(), process);
        assertFalse(RecordingIndex.sameOwner(owner, stale));
        assertFalse(RecordingIndex.sameOwner(owner, null));
        assertTrue(RecordingIndex.sameOwner(owner, owner));
    }

    @Test public void uidCapacityDoesNotEvictExistingEvidence() {
        for (int i = 0; i < RecordingIndex.UID_CAPACITY; i++)
            assertTrue(index.put(row(new Object(), i, owner.uid(), false, false), owner));
        assertFalse(index.put(row(new Object(), 1000, owner.uid(), false, false), owner));
        assertEquals(RecordingIndex.UID_CAPACITY, index.size());
        assertTrue(index.put(row(new Object(), 1001, owner.uid() + 1, false, false), null));
    }

    @Test public void globalCapacityIsBounded() {
        for (int i = 0; i < RecordingIndex.CAPACITY; i++)
            assertTrue(index.put(row(new Object(), i, 10000 + i, false, false), null));
        assertFalse(index.put(row(new Object(), 9999, 99999, false, false), null));
        assertEquals(RecordingIndex.CAPACITY, index.size());
    }

    @Test public void oldReleaseIdentityCannotRemoveReplacementEvenWithSameRiid() {
        Object old = new Object(), replacement = new Object();
        index.put(row(old, 1, owner.uid(), false, false), owner);
        index.remove(old);
        index.configuration(row(replacement, 1, owner.uid(), true, false), owner, true, 100);
        index.remove(old);
        assertEquals(5100, index.get(replacement).deadline());
    }

    @Test public void deadOwnerTombstoneCannotBeRevivedBySnapshot() {
        Object id = new Object();
        var row = row(id, 1, owner.uid(), true, false);
        index.configuration(row, owner, true, 100);
        index.expire(id);
        index.configuration(row, owner, false, 200);
        assertEquals(0, index.get(id).deadline());
    }

    @Test public void staleQueriesAndTimeoutsCannotPublish() {
        assertTrue(RecordingIndex.current(1, 1, 2, 2, 3, 3, true));
        assertFalse(RecordingIndex.current(1, 2, 2, 2, 3, 3, true));
        assertFalse(RecordingIndex.current(1, 1, 2, 3, 3, 3, true));
        assertFalse(RecordingIndex.current(1, 1, 2, 2, 3, 4, true));
        assertFalse(RecordingIndex.current(1, 1, 2, 2, 3, 3, false));
    }

    @Test public void ownerUidMismatchCannotAttach() {
        Object id = new Object();
        index.put(row(id, 1, owner.uid() + 1, false, false), owner);
        assertNull(index.get(id).owner);
        index.client(id, owner, 0, 100);
        assertEquals(0, index.get(id).deadline());
    }

    @Test public void trustedStopRevokesOnlyMatchingPortIdentity() {
        Object first = new Object(), second = new Object();
        index.configuration(row(first, -1, owner.uid(), true, false), null, true, 100);
        index.configuration(row(second, -1, owner.uid(), true, false), null, true, 100);
        index.configuration(row(first, -1, owner.uid(), false, false), null, true, 200);
        assertEquals(0, index.get(first).deadline());
        assertEquals(5100, index.get(second).deadline());
    }

    @Test public void unknownWindowEndsAtLastTrustedEvidenceNotRepeatedClientEvent() {
        Object id = new Object();
        index.configuration(row(id, 1, owner.uid(), true, false), owner, true, 100);
        for (int time = 1000; time < 9000; time += 1000) index.client(id, owner, 0, time);
        assertEquals(5100, index.get(id).deadline());
        assertTrue(index.get(id).deadline() < 9000);
    }

    @Test public void totalQueryDeadlineIncludesQueueAndPackageLookupTime() {
        assertTrue(RecordingIndex.withinQueryDeadline(1499, 1500));
        assertFalse(RecordingIndex.withinQueryDeadline(1500, 1500));
        assertFalse(RecordingIndex.withinQueryDeadline(2000, 1500));
    }
}
