package io.github.adkimsm.cirno.services;

import io.github.adkimsm.cirno.entity.ServiceExecutionSnapshot;
import org.junit.Test;

import static org.junit.Assert.*;

public class ServiceExecutionIndexTest {
    private final Object service = new Object(), process = new Object(), owner = new Object(), state = new Object();

    private ServiceExecutionIndex.Row row(int count, long start, long timeout, boolean pending) {
        return new ServiceExecutionIndex.Row(service, process, 12, 10042, count, start, timeout, pending);
    }

    @Test public void onlyRealBumpWithSameLiveHostCreatesDispatch() {
        assertTrue(ServiceExecutionIndex.newBump(row(0, 0, 20, false), row(1, 10, 20, false)));
        assertTrue(ServiceExecutionIndex.newBump(row(1, 10, 20, false), row(2, 10, 20, false)));
        assertFalse(ServiceExecutionIndex.newBump(row(2, 10, 20, false), row(2, 15, 20, false)));
        assertFalse(ServiceExecutionIndex.newBump(row(2, 10, 20, false), row(1, 15, 20, false)));
        assertFalse(ServiceExecutionIndex.newBump(null, row(1, 10, 20, false)));
        assertFalse(ServiceExecutionIndex.newBump(row(0, 0, 20, false),
                new ServiceExecutionIndex.Row(service, new Object(), 12, 10042, 1, 10, 20, false)));
    }

    @Test public void clientAckRequiresUidAndKnownPidAndAnExecution() {
        var active = row(2, 10, 20, false);
        assertTrue(active.from(10042, 12));
        assertFalse(active.from(10042, 13));
        assertFalse(active.from(10041, 12));
        assertTrue(active.from(10042, 0));
        assertFalse(row(0, 10, 20, false).from(10042, 12));
    }

    @Test public void missingBinderPidDoesNotBypassUidOrLiveHostChecks() {
        assertFalse(row(2, 10, 20, false).from(10041, 0));
        assertFalse(row(2, 10, 20, false).from(110042, 0));
        assertFalse(row(2, 10, 20, false).from(10042, -1));
        assertFalse(row(0, 10, 20, false).from(10042, 0));
        assertFalse(new ServiceExecutionIndex.Row(service, null, 12, 10042, 1, 10, 20, false)
                .from(10042, 0));
        assertFalse(new ServiceExecutionIndex.Row(service, process, 0, 10042, 1, 10, 20, false)
                .from(10042, 0));
    }

    @Test public void cleanupAndPlatformTimeoutRearmDoNotManufactureDispatch() {
        var first = ServiceExecutionIndex.observe(null, row(1, 10, 20, false), owner, state, 1, true);
        var nested = ServiceExecutionIndex.observe(first, row(2, 14, 20, false), owner, state, 1, true);
        var done = ServiceExecutionIndex.observe(nested, row(1, 14, 200, false), owner, state, 1, false);
        var rearm = ServiceExecutionIndex.observe(done, row(1, 30, 200, false), owner, state, 1, false);
        assertEquals(10, first.dispatch().start());
        assertEquals(14, nested.dispatch().start());
        assertSame(nested.dispatch(), done.dispatch());
        assertEquals(20, done.dispatch().timeout());
        assertEquals(215, done.row().deadline());
        assertSame(nested.dispatch(), rearm.dispatch());
        assertEquals(231, rearm.row().deadline());
        assertEquals(0, row(0, 30, 200, false).deadline());
    }

    @Test public void newDispatchInTheSameClockTickInvalidatesQueuedEvidence() {
        var first = ServiceExecutionIndex.observe(null, row(1, 10, 20, false), owner, state, 1, true);
        var second = ServiceExecutionIndex.observe(first, row(2, 10, 20, false), owner, state, 1, true);
        assertEquals(first.dispatch(), second.dispatch());
        assertNotSame(first.dispatch(), second.dispatch());
    }

    @Test public void identityAndEpochFenceSameNamedReplacement() {
        var first = ServiceExecutionIndex.observe(null, row(1, 10, 20, false), owner, state, 1, true);
        assertTrue(first.matches(owner, state, 1));
        assertFalse(first.matches(owner, state, 2));
        assertFalse(first.matches(owner, new Object(), 1));
        assertFalse(first.matches(new Object(), state, 1));
        assertFalse(first.row().sameProcess(new ServiceExecutionIndex.Row(service, new Object(), 12, 10042, 1, 10, 20, false)));
    }

    @Test public void oneOfSeveralServicesCompletingDoesNotRemoveTheOthers() {
        var index = new ServiceExecutionIndex();
        Object firstToken = new String("same"), secondToken = new String("same");
        index.put(ServiceExecutionIndex.observe(null, new ServiceExecutionIndex.Row(firstToken, process, 12,
                10042, 1, 10, 20, false), owner, state, 1, true));
        index.put(ServiceExecutionIndex.observe(null, new ServiceExecutionIndex.Row(secondToken, process, 12,
                10042, 1, 15, 20, false), owner, state, 1, true));
        index.remove(firstToken);
        assertEquals(1, index.forProcess(process).size());
        assertEquals(1, index.forOwner(owner).size());
        assertSame(secondToken, index.forOwner(owner).getFirst().row().service());
        index.removeOwner(owner);
        assertEquals(0, index.size());
    }

    @Test public void overflowDoesNotEvictKnownExecution() {
        var index = new ServiceExecutionIndex();
        var first = ServiceExecutionIndex.observe(null, row(1, 10, 20, false), owner, state, 1, true);
        assertTrue(index.put(first));
        for (int i = 1; i < ServiceExecutionIndex.CAPACITY; i++) {
            var next = new ServiceExecutionIndex.Row(new Object(), process, 12, 10042, 1, 10, 20, false);
            assertTrue(index.put(ServiceExecutionIndex.observe(null, next, owner, state, 1, true)));
        }
        var extra = new ServiceExecutionIndex.Row(new Object(), process, 12, 10042, 1, 11, 20, false);
        assertFalse(index.put(ServiceExecutionIndex.observe(null, extra, owner, state, 1, true)));
        assertSame(first, index.get(service));
        assertEquals(ServiceExecutionIndex.CAPACITY, index.size());
        index.remove(service);
        assertTrue(index.put(ServiceExecutionIndex.observe(null, extra, owner, state, 1, true)));
        index.clear();
        assertEquals(0, index.size());
    }

    @Test public void deferredPlatformTimeoutAndQueryHaveSeparateFixedWindows() {
        var held = row(1, 10, 20_000, true);
        assertEquals(0, held.deadline());
        assertEquals(1510, held.pendingUntil());
        assertEquals(30_001, row(1, 10_000, 20_000, false).deadline());
        var snapshot = new ServiceExecutionSnapshot(null, 1, 1, 2000, 1510, 3030, true, false);
        assertEquals(1000, snapshot.remaining(1000, 9000));
        assertEquals(30, snapshot.remaining(2500, 3000));
        assertEquals(0, snapshot.remaining(2500, 3030));
        assertFalse(snapshot.needsQuery(2500)); // expired request cannot repeatedly renew grace
    }

    @Test public void deadlineBoundaryRequestsQueryAndCompletionDoesNotAddAnotherDelay() {
        var active = new ServiceExecutionSnapshot(null, 1, 1, 201, 0, 0, false, false);
        assertFalse(active.needsQuery(200));
        assertEquals(1, active.remaining(200, 9000));
        assertTrue(active.needsQuery(201));
        var ended = new ServiceExecutionSnapshot(null, 1, 2, 0, 0, 0, false, false);
        assertFalse(ended.needsQuery(201));
        assertEquals(0, ended.remaining(201, 9000));
    }
}
