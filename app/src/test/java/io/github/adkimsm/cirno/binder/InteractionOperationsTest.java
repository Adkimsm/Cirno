package io.github.adkimsm.cirno.binder;

import static org.junit.Assert.*;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.Test;

public class InteractionOperationsTest {
    @Test public void invalidatedTileBindCannotKeepSuccessfulRecovery() {
        var current = new AtomicBoolean(true);
        var item = table.publish(token, session, source, new Object(), List.of(FIRST), current::get,
                cancelled::incrementAndGet, NOW);
        var claim = table.claimOrResumeTile(item, NOW);
        assertTrue(claim.takeTileBind(FIRST, NOW));
        current.set(false);
        claim.deliveredTileBind(true, NOW);
        assertFalse(claim.takeTileClick(FIRST, NOW));
        assertNull(table.tileCandidateByToken(token, session.host(), NOW));
        assertEquals(1, cancelled.get());
    }

    @Test public void failedTileClickWhileBindingCancelsOnceAndLateBindCannotReviveIt() {
        var claim = table.claimOrResumeTile(publish(token, session, List.of(FIRST)), NOW);
        assertTrue(claim.takeTileBind(FIRST, NOW));
        assertTrue(claim.takeTileClick(FIRST, NOW));
        claim.finishTileClick(false);
        claim.deliveredTileBind(true, NOW);
        assertFalse(claim.matchesTileBind(FIRST, NOW));
        assertFalse(claim.takeTileClick(FIRST, NOW));
        assertEquals(1, cancelled.get());
    }

    @Test public void tileClickCanFinishBeforeBindReturnsButFailureStillCancelsOnlyThatOperation() {
        var first = table.claimOrResumeTile(publish(token, session, List.of(FIRST)), NOW);
        var second = table.claimOrResumeTile(publish(new Object(), session, List.of(SECOND)), NOW);
        assertTrue(first.takeTileBind(FIRST, NOW));
        assertTrue(first.takeTileClick(FIRST, NOW));
        first.finishTileClick(true);
        assertNotNull(table.tileCandidateByToken(token, session.host(), NOW));
        first.deliveredTileBind(false, NOW);
        assertEquals(1, cancelled.get());
        assertNull(table.tileCandidateByToken(token, session.host(), NOW));
        assertTrue(second.takeTileClick(SECOND, NOW));
        second.finishTileClick(true);
        assertEquals(1, cancelled.get());
    }

    @Test public void tileClickBeforeSuccessfulBindReturnCompletesOnce() {
        var claim = table.claimOrResumeTile(publish(token, session, List.of(FIRST)), NOW);
        assertTrue(claim.takeTileBind(FIRST, NOW));
        assertTrue(claim.takeTileClick(FIRST, NOW));
        claim.finishTileClick(true);
        claim.deliveredTileBind(true, NOW);
        assertNull(table.tileCandidateByToken(token, session.host(), NOW));
        assertFalse(claim.takeTileClick(FIRST, NOW));
        assertEquals(0, cancelled.get());
    }

    @Test public void cancellingClaimedTileDoesNotCancelOtherOrPermitReplay() {
        var first = publish(token, session, List.of(FIRST));
        var claim = table.claimOrResumeTile(first, NOW);
        assertTrue(claim.takeTileBind(FIRST, NOW));
        var second = publish(new Object(), session, List.of(SECOND));
        table.cancelTile(first, session(40));
        assertTrue(claim.matchesTileBind(FIRST, NOW));
        table.cancelTile(first, session);
        claim.deliveredTileBind(true, NOW);
        assertFalse(claim.takeTileClick(FIRST, NOW));
        assertNotNull(table.claim(second, NOW));
        table.cancelTile(first, session);
        assertEquals(1, cancelled.get());
    }

    @Test public void derivedTileActivityCannotExtendOriginalClaimDeadline() {
        var item = table.publishUntil(token, session, source, new Object(), List.of(FIRST), () -> true,
                cancelled::incrementAndGet, NOW + 4000, NOW + InteractionOperations.CLAIM_WINDOW_MS);
        assertNotNull(item);
        assertEquals(NOW + InteractionOperations.CLAIM_WINDOW_MS, item.expiresAt());
        assertNull(table.claim(item, item.expiresAt()));
        assertEquals(1, cancelled.get());
        assertNull(table.publishUntil(new Object(), session, source, new Object(), List.of(FIRST), () -> true,
                cancelled::incrementAndGet, NOW, NOW));
    }

    @Test public void tileBindingAndClickShareOneClaimWithNoReplay() {
        var item = publish(token, session, List.of(FIRST));
        var claim = table.claimOrResumeTile(item, NOW);
        assertTrue(claim.takeTileBind(FIRST, NOW));
        assertFalse(claim.takeTileBind(FIRST, NOW));
        assertTrue(claim.matchesTileBind(FIRST, NOW));
        assertFalse(claim.matchesTileBind(SECOND, NOW));
        claim.deliveredTileBind(true, NOW);
        assertSame(claim, table.claimOrResumeTile(item, NOW));
        assertFalse(claim.takeTileBind(FIRST, NOW));
        assertFalse(claim.take(FIRST, NOW));
        assertFalse(claim.enqueueBroadcast(0, FIRST, NOW));
        assertTrue(claim.takeTileClick(FIRST, NOW));
        claim.finishTileClick(true);
        assertFalse(claim.takeTileClick(FIRST, NOW));
        assertNull(table.tileCandidate(token, session.host(), source, NOW));
        assertEquals(0, cancelled.get());
    }

    @Test public void alreadyBoundTileCanClickWithoutInventingBindStep() {
        var claim = table.claimOrResumeTile(publish(token, session, List.of(FIRST)), NOW);
        assertTrue(claim.takeTileClick(FIRST, NOW));
        claim.finishTileClick(true);
        assertFalse(claim.takeTileBind(FIRST, NOW));
        assertEquals(0, cancelled.get());
    }

    @Test public void failedTileBindCancelsRecoveryAndRejectsClick() {
        var claim = table.claimOrResumeTile(publish(token, session, List.of(FIRST)), NOW);
        assertTrue(claim.takeTileBind(FIRST, NOW));
        claim.deliveredTileBind(false, NOW);
        assertFalse(claim.takeTileClick(FIRST, NOW));
        assertEquals(1, cancelled.get());
    }

    @Test public void tileCannotReuseActivityBroadcastOrExpiredOperation() {
        var activity = table.claim(publish(token, session, List.of(FIRST)), NOW);
        assertTrue(activity.take(FIRST, NOW));
        assertFalse(activity.takeTileBind(FIRST, NOW));
        assertFalse(activity.takeTileClick(FIRST, NOW));
        var broadcast = table.claim(publish(new Object(), session, List.of(FIRST)), NOW);
        assertTrue(broadcast.enqueueBroadcast(0, FIRST, NOW));
        assertFalse(broadcast.takeTileClick(FIRST, NOW));
        var tile = table.claimOrResumeTile(publish(new Object(), session, List.of(FIRST)), NOW);
        assertFalse(tile.takeTileClick(FIRST, NOW + InteractionOperations.CLAIM_WINDOW_MS));
    }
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
        assertNull(table.claim(item, NOW));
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
        assertTrue(claim.delivered(FIRST, NOW));
        table.cancel(token, session);
        assertTrue(claim.take(SECOND, NOW));
        assertTrue(claim.delivered(SECOND, NOW));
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

    @Test public void stackCannotAdvanceBeforeActualDelivery() {
        var claim = table.claim(publish(token, session, List.of(FIRST, SECOND)), NOW);
        assertEquals(0, claim.nextIndex());
        assertTrue(claim.take(FIRST, NOW));
        assertEquals(1, claim.nextIndex());
        assertFalse(claim.take(SECOND, NOW));
        assertTrue(claim.delivered(FIRST, NOW));
        assertTrue(claim.take(SECOND, NOW));
        assertTrue(claim.delivered(SECOND, NOW));
        claim.finish(true);
        assertEquals(0, cancelled.get());
    }

    @Test public void previouslyTakenTargetCannotAuthorizeNextStackEntry() {
        var claim = table.claim(publish(token, session, List.of(FIRST, SECOND)), NOW);
        assertTrue(claim.take(FIRST, NOW));
        assertTrue(claim.matchesTaken(FIRST, NOW));
        assertTrue(claim.delivered(FIRST, NOW));
        assertFalse(claim.matchesTaken(FIRST, NOW));
        assertTrue(claim.take(SECOND, NOW));
        assertFalse(claim.matchesTaken(FIRST, NOW));
        assertTrue(claim.matchesTaken(SECOND, NOW));
        claim.finish(true);
        assertEquals(1, cancelled.get()); // A matched but unstarted last Activity is not success.
    }

    @Test public void failedFinalResolutionMakesWholeClaimUnusable() {
        var claim = table.claim(publish(token, session, List.of(FIRST, SECOND)), NOW);
        assertTrue(claim.take(FIRST, NOW));
        claim.reject();
        assertFalse(claim.matchesTaken(FIRST, NOW));
        assertFalse(claim.delivered(FIRST, NOW));
        assertFalse(claim.take(SECOND, NOW));
        claim.finish(true);
        claim.finish(false);
        assertEquals(1, cancelled.get());
    }

    @Test public void identicalActivitiesStillRequireSeparateOrderedDeliveries() {
        var claim = table.claim(publish(token, session, List.of(FIRST, FIRST)), NOW);
        assertTrue(claim.take(FIRST, NOW));
        assertFalse(claim.take(FIRST, NOW));
        assertTrue(claim.delivered(FIRST, NOW));
        assertTrue(claim.take(FIRST, NOW));
        assertTrue(claim.delivered(FIRST, NOW));
        assertFalse(claim.take(FIRST, NOW));
        claim.finish(true);
        assertEquals(0, cancelled.get());
    }

    @Test public void missingOrWrongDeliveryCannotBeTurnedIntoSuccess() {
        var claim = table.claim(publish(token, session, List.of(FIRST)), NOW);
        assertFalse(claim.delivered(FIRST, NOW));
        assertFalse(claim.take(FIRST, NOW));
        claim.finish(true);
        var second = table.claim(publish(new Object(), session, List.of(FIRST)), NOW);
        assertTrue(second.take(FIRST, NOW));
        assertFalse(second.delivered(SECOND, NOW));
        second.finish(true);
        assertEquals(2, cancelled.get());
    }

    @Test public void expiryReclaimsClaimedCapacityAndCancelsOnlyOnce() {
        var claim = table.claim(publish(token, session, List.of(FIRST, SECOND)), NOW);
        assertTrue(claim.take(FIRST, NOW));
        assertTrue(claim.delivered(FIRST, NOW));
        table.expire(NOW + InteractionOperations.CLAIM_WINDOW_MS);
        assertFalse(claim.take(SECOND, NOW));
        claim.finish(false);
        table.clear();
        assertEquals(1, cancelled.get());
    }

    @Test public void stepLimitRejectsOversizedStackWithoutEvictingExistingOperation() {
        var item = publish(token, session, List.of(FIRST));
        assertNull(publish(new Object(), session, java.util.Collections.nCopies(
                InteractionOperations.MAX_STEPS + 1, FIRST)));
        assertSame(item, table.candidate(token, session.host(), source, NOW));
        assertNotNull(publish(new Object(), session, java.util.Collections.nCopies(
                InteractionOperations.MAX_STEPS, FIRST)));
    }

    @Test public void broadcastReceiversCanQueueInPlatformOrderOnlyOnceEach() {
        var claim = table.claim(publish(token, session, List.of(FIRST, SECOND)), NOW);
        assertTrue(claim.enqueueBroadcast(1, SECOND, NOW));
        assertFalse(claim.canEnqueueBroadcast(1, NOW));
        assertFalse(claim.enqueueBroadcast(1, SECOND, NOW));
        assertTrue(claim.canEnqueueBroadcast(0, NOW));
        assertTrue(claim.enqueueBroadcast(0, FIRST, NOW));
        claim.finishBroadcast(true);
        assertEquals(0, cancelled.get());
        assertFalse(claim.enqueueBroadcast(0, FIRST, NOW));
    }

    @Test public void broadcastCandidateFilteringDoesNotRequireDispatchingRejectedTargets() {
        var claim = table.claim(publish(token, session, List.of(FIRST, SECOND)), NOW);
        assertFalse(claim.enqueueBroadcast(-1, FIRST, NOW));
        assertFalse(claim.enqueueBroadcast(0, SECOND, NOW));
        assertFalse(claim.enqueueBroadcast(2, SECOND, NOW));
        assertTrue(claim.enqueueBroadcast(1, SECOND, NOW));
        claim.finishBroadcast(true);
        assertEquals(0, cancelled.get());
    }

    @Test public void emptyFailedExpiredAndInvalidatedBroadcastsCancelRecovery() {
        var empty = table.claim(publish(token, session, List.of(FIRST)), NOW);
        empty.finishBroadcast(true);
        var failed = table.claim(publish(new Object(), session, List.of(FIRST)), NOW);
        assertTrue(failed.enqueueBroadcast(0, FIRST, NOW));
        failed.finishBroadcast(false);
        var expired = table.claim(publish(new Object(), session, List.of(FIRST)), NOW);
        assertFalse(expired.enqueueBroadcast(0, FIRST, NOW + InteractionOperations.CLAIM_WINDOW_MS));
        expired.finishBroadcast(true);
        var stale = table.claim(publish(new Object(), session, List.of(FIRST)), NOW);
        table.invalidate(session);
        assertFalse(stale.enqueueBroadcast(0, FIRST, NOW));
        stale.finishBroadcast(true);
        assertEquals(4, cancelled.get());
    }

    @Test public void equalDynamicReceiverOwnersStillUseIndependentPreparedIndices() {
        var claim = table.claim(publish(token, session, List.of(FIRST, FIRST)), NOW);
        assertTrue(claim.enqueueBroadcast(0, FIRST, NOW));
        assertFalse(claim.enqueueBroadcast(0, FIRST, NOW));
        assertTrue(claim.enqueueBroadcast(1, FIRST, NOW));
        table.cancel(token, session);
        claim.finishBroadcast(true);
        assertEquals(0, cancelled.get());
    }

    @Test public void broadcastAndOrderedActivityStagesCannotBeMixed() {
        var broadcast = table.claim(publish(token, session, List.of(FIRST, SECOND)), NOW);
        assertTrue(broadcast.enqueueBroadcast(0, FIRST, NOW));
        assertFalse(broadcast.take(FIRST, NOW));
        broadcast.finish(true);
        var activities = table.claim(publish(new Object(), session, List.of(FIRST, SECOND)), NOW);
        assertTrue(activities.take(FIRST, NOW));
        assertTrue(activities.delivered(FIRST, NOW));
        assertFalse(activities.enqueueBroadcast(1, SECOND, NOW));
        activities.finishBroadcast(true);
        assertEquals(2, cancelled.get());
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
