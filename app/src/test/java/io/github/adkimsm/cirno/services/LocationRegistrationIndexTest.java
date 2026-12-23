package io.github.adkimsm.cirno.services;

import org.junit.Test;

import static org.junit.Assert.*;

public class LocationRegistrationIndexTest {
    private LocationRegistrationIndex.Entry entry(Object manager, Object registration,
            Object binder, int uid, Object process, long deadline) {
        return new LocationRegistrationIndex.Entry(manager, registration, binder, "gps", "owner",
                uid, 12, 0, deadline, new Object(), new Object(), process);
    }

    @Test public void oneBinderCanOwnSeveralProvidersAndOneRemovalDoesNotEndAll() {
        var index = new LocationRegistrationIndex();
        Object binder = new Object(), first = new Object(), second = new Object();
        assertTrue(index.add(entry(new Object(), first, binder, 10001, new Object(), 100), 0));
        assertTrue(index.add(entry(new Object(), second, binder, 10001, new Object(), 100), 0));
        index.remove(first);
        assertEquals(1, index.size());
        assertSame(second, index.snapshot().getFirst().registration());
        index.removeBinder(binder);
        index.removeBinder(binder);
        assertEquals(0, index.size());
    }

    @Test public void independentBindersAndProcessDeathAreNotUidWide() {
        var index = new LocationRegistrationIndex();
        Object firstProcess = new Object(), secondProcess = new Object();
        Object second = new Object();
        index.add(entry(new Object(), new Object(), new Object(), 10001, firstProcess, 100), 0);
        index.add(entry(new Object(), second, new Object(), 10001, secondProcess, 100), 0);
        index.removeProcess(firstProcess);
        assertEquals(1, index.size());
        assertSame(second, index.snapshot().getFirst().registration());
    }

    @Test public void replacementAndNestedCallbacksAreIdempotentByObjectIdentity() {
        var index = new LocationRegistrationIndex();
        Object manager = new Object(), old = new String("same"), replacement = new String("same");
        Object binder = new Object();
        index.add(entry(manager, old, binder, 10001, new Object(), 100), 0);
        index.remove(old);
        index.add(entry(manager, replacement, binder, 10001, new Object(), 100), 0);
        index.remove(old); // late old callback must never remove the equal replacement
        index.add(entry(manager, replacement, binder, 10001, new Object(), 100), 0);
        assertEquals(1, index.size());
        assertSame(replacement, index.snapshot().getFirst().registration());
    }

    @Test public void expiredRegistrationCannotCreateEvidence() {
        var index = new LocationRegistrationIndex();
        assertTrue(index.add(entry(new Object(), new Object(), new Object(), 10001, null, 100), 100));
        assertEquals(0, index.size());
    }

    @Test public void perUidOverflowDoesNotEvictEvidenceAndUnknownDoesNotRenew() {
        var index = new LocationRegistrationIndex();
        Object manager = new Object();
        for (int i = 0; i < 128; i++)
            assertTrue(index.add(entry(manager, new Object(), new Object(), 10001, null, 9999), 10));
        assertFalse(index.add(entry(manager, new Object(), new Object(), 10001, null, 9999), 10));
        assertEquals(128, index.size());
        assertTrue(index.isUnknown(10001));
        assertEquals(1510, index.unknownDeadline(10001));
        index.markUnknown(10001, 2000);
        assertEquals(1510, index.unknownDeadline(10001));
        assertFalse(index.isUnknown(10002));
        index.removeManager(manager);
        assertEquals(0, index.size());
        assertTrue(index.isUnknown(10001)); // deleting a row is not a complete recovery scan
        index.clearUnknown();
        assertFalse(index.isUnknown(10001));
    }

    @Test public void globalCapacityIsBoundedAndRemovalReclaimsOnlyActualRows() {
        var index = new LocationRegistrationIndex();
        Object firstManager = new Object();
        for (int i = 0; i < 4096; i++)
            assertTrue(index.add(entry(i == 0 ? firstManager : new Object(), new Object(),
                    new Object(), 10000 + i, null, Long.MAX_VALUE), 0));
        assertFalse(index.add(entry(new Object(), new Object(), new Object(), 20000, null,
                Long.MAX_VALUE), 0));
        assertEquals(4096, index.size());
        assertTrue(index.needsScanOnRemoval(index.snapshot().getFirst().registration()));
        index.removeManager(firstManager);
        assertTrue(index.add(entry(new Object(), new Object(), new Object(), 20000, null,
                Long.MAX_VALUE), 1));
        assertEquals(4096, index.size());
        assertTrue(index.isUnknown(20000));
    }

    @Test public void unindexedRemovalAfterUidOverflowRequiresFreshCompleteScan() {
        var index = new LocationRegistrationIndex();
        Object manager = new Object(), rejected = new Object(), unrelated = new Object();
        int uid = 10001;
        for (int i = 0; i < LocationRegistrationIndex.UID_CAPACITY; i++)
            assertTrue(index.add(entry(manager, new Object(), new Object(), uid, null, 9999), 0));
        var live = index.snapshot();
        assertFalse(index.needsScanOnRemoval(rejected));
        assertFalse(index.add(entry(manager, rejected, new Object(), uid, null, 9999), 0));
        assertTrue(index.add(entry(new Object(), unrelated, new Object(), uid + 1, null, 9999), 0));
        assertFalse(index.needsScanOnRemoval(unrelated));
        assertTrue(index.needsScanOnRemoval(live.getFirst().registration()));
        assertTrue(index.needsScanOnRemoval(rejected));
        index.remove(rejected);
        assertEquals(LocationRegistrationIndex.UID_CAPACITY + 1, index.size());
        assertTrue(index.isUnknown(uid));
        assertEquals(LocationRegistrationIndex.UNKNOWN_MS, index.unknownDeadline(uid));

        index.removeManager(manager);
        for (var row : live) assertTrue(index.add(row, 2000));
        assertTrue(index.isUnknown(uid));
        index.clearUnknown();
        assertFalse(index.isUnknown(uid));
        assertFalse(index.needsScanOnRemoval(rejected));
    }

    @Test public void unknownUidCapacityFallsBackToBoundedGlobalUncertainty() {
        var index = new LocationRegistrationIndex();
        for (int i = 0; i < 257; i++) index.markUnknown(10000 + i, 100);
        assertTrue(index.isUnknown(90000));
        assertEquals(1600, index.unknownDeadline(90000));
        index.markAllUnknown(10000);
        assertEquals(1600, index.unknownDeadline(90000));
    }
}
