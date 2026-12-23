package io.github.adkimsm.cirno.binder;

import static org.junit.Assert.*;
import org.junit.Test;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

public class TileBindAttemptsTest {
    private static final long NOW = 100;
    private static InteractionSessions.Session session(int pid) {
        return new InteractionSessions.Session(new Object(), new InteractionSessions.Host(
                InteractionHost.SYSTEM_UI, 1000, pid, new Object(), 1, new Object()), 1, () -> {});
    }
    private static InteractionOperations.Target target(int uid, int user, long version) {
        return new InteractionOperations.Target("target", "target.Tile", uid, user, version);
    }
    private final TileBindAttempts table = new TileBindAttempts();
    private final Object token = new Object(), manager = new Object();
    private final InteractionSessions.Session owner = session(40);
    private final InteractionOperations.Target target = target(12345, 0, 1);

    @Test public void resultRequiresExactSessionAndIsConsumedOnce() {
        var item = table.publish(token, owner, manager, target, NOW);
        assertNotNull(item);
        assertSame(item, table.claim(token, owner.host(), manager, "target", "target.Tile", 0, NOW));
        table.finish(item, true, false, NOW);
        assertEquals(InteractionProtocol.ATTEMPT_UNKNOWN, table.take(token, session(40), NOW));
        assertEquals(InteractionProtocol.ATTEMPT_BLOCKED, table.take(token, owner, NOW));
        assertEquals(InteractionProtocol.ATTEMPT_UNKNOWN, table.take(token, owner, NOW));
    }
    @Test public void wrongTransportCannotClaimOrConsumeAttempt() {
        var item = table.publish(token, owner, manager, target, NOW);
        assertNull(table.claim(token, session(40).host(), manager, "target", "target.Tile", 0, NOW));
        assertNull(table.claim(token, owner.host(), new Object(), "target", "target.Tile", 0, NOW));
        assertNull(table.claim(token, owner.host(), null, "target", "target.Tile", 0, NOW));
        assertNull(table.claim(token, owner.host(), manager, "other", "target.Tile", 0, NOW));
        assertNull(table.claim(token, owner.host(), manager, "target", "other.Tile", 0, NOW));
        assertNull(table.claim(token, owner.host(), manager, "target", "target.Tile", 1, NOW));
        assertSame(item, table.claim(token, owner.host(), manager, "target", "target.Tile", 0, NOW));
        assertNull(table.claim(token, owner.host(), manager, "target", "target.Tile", 0, NOW));
    }
    @Test public void finalTargetChecksUidUserAndVersion() {
        var item = table.publish(token, owner, manager, target, NOW);
        assertFalse(table.matches(item, target, NOW));
        table.claim(token, owner.host(), manager, "target", "target.Tile", 0, NOW);
        assertFalse(table.matches(item, target(12346, 0, 1), NOW));
        assertFalse(table.matches(item, target(12345, 1, 1), NOW));
        assertFalse(table.matches(item, target(12345, 0, 2), NOW));
        assertTrue(table.matches(item, target, NOW));
    }
    @Test public void platformFailureDoesNotBecomePolicyBlockedAndFinishCannotBeOverwritten() {
        var item = table.publish(token, owner, manager, target, NOW);
        table.claim(token, owner.host(), manager, "target", "target.Tile", 0, NOW);
        table.finish(item, false, false, NOW);
        table.finish(item, true, false, NOW);
        assertEquals(InteractionProtocol.ATTEMPT_PLATFORM_FAILED, table.take(token, owner, NOW));
    }
    @Test public void acceptedPlatformResultIsSeparateFromPolicyBlock() {
        var item = table.publish(token, owner, manager, target, NOW);
        table.claim(token, owner.host(), manager, "target", "target.Tile", 0, NOW);
        table.finish(item, false, true, NOW);
        assertEquals(InteractionProtocol.ATTEMPT_PLATFORM_ACCEPTED, table.take(token, owner, NOW));
    }

    @Test public void contradictoryPlatformSuccessCannotProduceDeferredResult() {
        var item = table.publish(token, owner, manager, target, NOW);
        table.claim(token, owner.host(), manager, "target", "target.Tile", 0, NOW);
        table.finish(item, true, true, NOW);
        assertEquals(InteractionProtocol.ATTEMPT_UNKNOWN, table.take(token, owner, NOW));
    }
    @Test public void unreportedAndExpiredResultsAreUnknown() {
        var item = table.publish(token, owner, manager, target, NOW);
        table.claim(token, owner.host(), manager, "target", "target.Tile", 0, NOW);
        assertEquals(InteractionProtocol.ATTEMPT_UNKNOWN, table.take(token, owner, NOW));
        table.finish(item, true, false, NOW);
        assertNotNull(table.publish(token, owner, manager, target, NOW));
        assertNull(table.claim(token, owner.host(), manager, "target", "target.Tile", 0, NOW + TileBindAttempts.TTL_MS));
    }
    @Test public void invalidationAndClearRevokeInFlightReports() {
        var item = table.publish(token, owner, manager, target, NOW);
        table.claim(token, owner.host(), manager, "target", "target.Tile", 0, NOW);
        table.invalidate(owner);
        table.finish(item, true, false, NOW);
        assertEquals(InteractionProtocol.ATTEMPT_UNKNOWN, table.take(token, owner, NOW));
        assertNotNull(table.publish(token, owner, manager, target, NOW));
        table.clear();
        assertNull(table.claim(token, owner.host(), manager, "target", "target.Tile", 0, NOW));
    }
    @Test public void sessionAndGlobalCapacityDoNotEvictUnconsumedResults() {
        for (int host = 0; host < TileBindAttempts.GLOBAL_CAPACITY / TileBindAttempts.SESSION_CAPACITY; host++) {
            var session = host == 0 ? owner : session(host + 40);
            for (int i = 0; i < TileBindAttempts.SESSION_CAPACITY; i++)
                assertNotNull(table.publish(host == 0 && i == 0 ? token : new Object(), session, manager, target, NOW));
            assertNull(table.publish(new Object(), session, manager, target, NOW));
        }
        assertNull(table.publish(new Object(), session(100), manager, target, NOW));
        assertNotNull(table.claim(token, owner.host(), manager, "target", "target.Tile", 0, NOW));
        table.expire(NOW + TileBindAttempts.TTL_MS);
        assertNotNull(table.publish(new Object(), owner, manager, target, NOW + TileBindAttempts.TTL_MS));
    }
    @Test public void concurrentClaimsHaveOneWinner() throws Exception {
        table.publish(token, owner, manager, target, NOW);
        var start = new CountDownLatch(1);
        var first = new FutureTask<>(() -> { start.await(); return table.claim(token, owner.host(), manager, "target", "target.Tile", 0, NOW); });
        var second = new FutureTask<>(() -> { start.await(); return table.claim(token, owner.host(), manager, "target", "target.Tile", 0, NOW); });
        new Thread(first).start(); new Thread(second).start(); start.countDown();
        assertTrue((first.get(5, TimeUnit.SECONDS) == null) != (second.get(5, TimeUnit.SECONDS) == null));
    }
}
