package nep.timeline.cirno.binder;

import static org.junit.Assert.*;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.Test;

public class InteractionOperationsTest {
    private static final long NOW = 100;
    private static final InteractionOperations.Target FIRST = target("First", 12345, 0, 1);
    private static final InteractionOperations.Target SECOND = target("Second", 12345, 0, 1);
    private final InteractionOperations table = new InteractionOperations();
    private final Object token = new Object();
    private final Object source = new Object();
    private final AtomicInteger cancelled = new AtomicInteger();
    private final InteractionSessions.Session session = session(40);

    @Test public void candidateRequiresExactTokenSourceAndProcess() {
        var item = publish(token, session, List.of(FIRST));
        assertSame(item, table.candidate(token, session.host(), source, NOW));
        assertNull(table.candidate(new Object(), session.host(), source, NOW));
        assertNull(table.candidate(token, session.host(), new Object(), NOW));
        assertNull(table.candidate(token, session(40).host(), source, NOW));
        assertFalse(table.hasTransport(token, source, session.host().uid(), 41, NOW));
        assertTrue(table.hasTransport(token, source, session.host().uid(), 40, NOW));
    }

    @Test public void racingClaimsHaveExactlyOneWinner() throws Exception {
        var item = publish(token, session, List.of(FIRST));
        var start = new CountDownLatch(1);
        var first = new FutureTask<>(() -> { start.await(); return table.claim(item, NOW); });
        var second = new FutureTask<>(() -> { start.await(); return table.claim(item, NOW); });
        new Thread(first).start();
        new Thread(second).start();
        start.countDown();
        var a = first.get(5, TimeUnit.SECONDS);
        var b = second.get(5, TimeUnit.SECONDS);
        assertTrue((a == null) != (b == null));
        assertNull(table.candidate(token, session.host(), source, NOW));
        assertTrue((a != null ? a : b).take(FIRST, NOW));
    }

    @Test public void targetMismatchIsTerminalIncludingUserUidAndVersion() {
        for (var wrong : List.of(SECOND, target("First", 12346, 0, 1), target("First", 12345, 1, 1),
                target("First", 12345, 0, 2))) {
            var claim = table.claim(publish(new Object(), session, List.of(FIRST, SECOND)), NOW);
            assertFalse(claim.take(wrong, NOW));
            assertFalse(claim.take(FIRST, NOW));
            claim.finish(true);
        }
        assertEquals(4, cancelled.get());
    }

    @Test public void finishFromClientCannotCancelInFlightSteps() {
        var claim = table.claim(publish(token, session, List.of(FIRST, SECOND)), NOW);
        assertTrue(claim.take(FIRST, NOW));
        table.cancel(token, session);
        assertTrue(claim.take(SECOND, NOW));
        assertFalse(claim.take(SECOND, NOW));
        claim.finish(true);
        assertEquals(0, cancelled.get());
    }

    @Test public void expiryAndStopInvalidateWithoutDoubleCancellation() {
        assertNotNull(publish(token, session, List.of(FIRST)));
        table.expire(NOW + InteractionOperations.CLAIM_WINDOW_MS);
        assertNull(table.candidate(token, session.host(), source, NOW + InteractionOperations.CLAIM_WINDOW_MS));
        assertEquals(1, cancelled.get());
        var claim = table.claim(publish(new Object(), session, List.of(FIRST)), NOW);
        table.invalidate(session);
        assertFalse(claim.take(FIRST, NOW));
        claim.finish(false);
        table.clear();
        assertEquals(2, cancelled.get());
    }

    @Test public void claimedOperationsStillCountTowardsHostLimit() {
        var claim = table.claim(publish(token, session, List.of(FIRST)), NOW);
        for (int i = 1; i < InteractionOperations.HOST_CAPACITY; i++) {
            assertNotNull(publish(new Object(), session, List.of(FIRST)));
        }
        assertNull(publish(new Object(), session, List.of(FIRST)));
        assertNotNull(publish(new Object(), session(41), List.of(FIRST)));
        claim.finish(false);
        assertNotNull(publish(new Object(), session, List.of(FIRST)));
    }

    @Test public void finalCheckRequiresAStillCurrentTakenTarget() {
        var current = new AtomicBoolean(true);
        var item = table.publish(token, session, source, new Object(), List.of(FIRST), current::get,
                cancelled::incrementAndGet, NOW);
        var claim = table.claim(item, NOW);
        assertFalse(claim.matchesTaken(FIRST, NOW));
        assertTrue(claim.take(FIRST, NOW));
        assertTrue(claim.matchesTaken(FIRST, NOW));
        assertFalse(claim.matchesTaken(SECOND, NOW));
        assertFalse(claim.matchesTaken(FIRST, NOW + InteractionOperations.CLAIM_WINDOW_MS));
        current.set(false);
        assertFalse(claim.matchesTaken(FIRST, NOW));
        claim.finish(false);
        assertEquals(1, cancelled.get());
    }

    @Test public void expiredOrReplacedRecoveryCannotClaim() {
        var item = table.publish(token, session, source, new Object(), List.of(FIRST), () -> false,
                cancelled::incrementAndGet, NOW);
        assertNull(table.claim(item, NOW));
        table.expire(NOW + InteractionOperations.CLAIM_WINDOW_MS);
        assertEquals(1, cancelled.get());
    }

    private InteractionOperations.Prepared publish(Object key, InteractionSessions.Session owner,
            List<InteractionOperations.Target> targets) {
        return table.publish(key, owner, source, new Object(), targets, () -> true, cancelled::incrementAndGet, NOW);
    }

    private static InteractionSessions.Session session(int pid) {
        var host = new InteractionSessions.Host(InteractionHost.SYSTEM_UI, 1000, pid, new Object(), 1, new Object());
        return new InteractionSessions.Session(new Object(), host, 1, () -> {});
    }

    private static InteractionOperations.Target target(String name, int uid, int user, int version) {
        return new InteractionOperations.Target("example.app", name, uid, user, version);
    }
}
