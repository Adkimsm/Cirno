package io.github.adkimsm.cirno.services;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.ArrayDeque;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

public class RecordingQuerySchedulingTest {
    private static final class Queue extends RecordingEvidence.QueryScheduler {
        final ArrayDeque<Runnable> workers = new ArrayDeque<>();
        final ArrayDeque<Runnable> audio = new ArrayDeque<>();
        final ArrayDeque<Runnable> watchdogs = new ArrayDeque<>();
        boolean rejectWorker, rejectWatchdog;
        long time;
        int reads;
        Runnable duringRead;

        @Override long now() { return time; }
        @Override boolean postWorker(Runnable task) { return !rejectWorker && workers.add(task); }
        @Override void cancelWorker(Runnable task) { workers.remove(task); }
        @Override boolean postAudio(Runnable task, long delay) {
            if (delay == 0) return audio.add(task);
            assertEquals(1_500L, delay); // No published owner, so no tick to drive recovery.
            return !rejectWatchdog && watchdogs.add(task);
        }
        @Override void cancelAudio(Runnable task) { watchdogs.remove(task); }
        @Override List<RecordingIndex.Row> snapshot(RecordingAdapter adapter, Object source) {
            reads++;
            Runnable callback = duringRead;
            duringRead = null;
            if (callback != null) callback.run();
            // Unowned platform row: exercise the actual merge without Android package lookups.
            return List.of(new RecordingIndex.Row(source, 7, null, -1, 1, true, false, true));
        }

        void publish() {
            while (!audio.isEmpty()) audio.remove().run();
        }

        void idle() {
            publish();
            assertTrue(workers.isEmpty());
            assertTrue(watchdogs.isEmpty());
        }
    }

    private final Queue queue = new Queue();
    private final Object monitor = new Object();
    private final RecordingEvidence.QueryScheduler original = RecordingEvidence.scheduler;

    @Before public void start() {
        RecordingEvidence.scheduler = queue;
        RecordingEvidence.start();
        RecordingEvidence.ready(null, false);
    }

    @After public void stop() {
        RecordingEvidence.stopForHotReload();
        RecordingEvidence.scheduler = original;
    }

    @Test public void blockedPlaybackWorkerRecoversOnceAfterLastEvidenceExpiresWithoutTicks()
            throws ReflectiveOperationException {
        RecordingEvidence.monitorAvailable(monitor);
        queue.workers.remove().run();
        queue.idle();
        var field = RecordingEvidence.class.getDeclaredField("index");
        field.setAccessible(true);
        RecordingIndex.Entry entry = ((RecordingIndex) field.get(null)).get(monitor);
        assertEquals(5_000L, entry.deadline());

        queue.time = 750;
        RecordingEvidence.onTick(RecordingEvidence.generation());
        queue.time = 2_250;
        queue.watchdogs.remove().run();
        queue.time = 5_001;
        queue.publish();
        assertEquals(1, queue.workers.size());
        queue.workers.remove().run(); // audioQuery finally dequeues the expired request.
        assertEquals(1, queue.reads);
        assertEquals(5_000L, entry.deadline());
        assertEquals(1, queue.workers.size());
        queue.workers.remove().run();
        assertEquals(2, queue.reads);
        assertEquals(10_001L, entry.deadline());
        queue.idle();
    }

    @Test public void queueAndReadShareOneBudgetEvenWhenWatchdogIsLate() {
        RecordingEvidence.monitorAvailable(monitor);
        Runnable late = queue.watchdogs.element();
        queue.time = 1_499;
        queue.duringRead = () -> queue.time++;
        queue.workers.remove().run();
        assertEquals(1, queue.reads);
        assertNull(RecordingEvidence.clientIdentity(7));
        late.run();
        queue.workers.remove().run();
        assertSame(monitor, RecordingEvidence.clientIdentity(7));
        queue.idle();
    }

    @Test public void repeatedTimeoutsAndTicksCannotRearmTheFollowUp() {
        RecordingEvidence.monitorAvailable(monitor);
        for (int attempt = 0; attempt < 2; attempt++) {
            queue.duringRead = () -> {
                queue.time += 1_500;
                queue.watchdogs.remove().run();
                for (int i = 0; i < 10; i++) RecordingEvidence.onTick(RecordingEvidence.generation());
                queue.publish();
            };
            assertEquals(1, queue.workers.size());
            queue.workers.remove().run();
            assertNull(RecordingEvidence.clientIdentity(7));
        }
        queue.idle();
        RecordingEvidence.onSystemReady();
        queue.workers.remove().run();
        assertSame(monitor, RecordingEvidence.clientIdentity(7));
        queue.idle();
    }

    @Test public void revisionRaceDuringTimeoutConfirmationGetsOnlyOneFreshPass() {
        RecordingEvidence.monitorAvailable(monitor);
        queue.time = 1_500; // Worker dequeued before the delayed watchdog ran.
        queue.workers.remove().run();
        assertEquals(0, queue.reads);
        for (int i = 0; i < 2; i++) {
            queue.duringRead = () -> RecordingEvidence.changed(new Object());
            queue.workers.remove().run();
            assertNull(RecordingEvidence.clientIdentity(7));
        }
        queue.idle();
        RecordingEvidence.changed(monitor);
        queue.workers.remove().run();
        assertSame(monitor, RecordingEvidence.clientIdentity(7));
        queue.idle();
    }

    @Test public void missingMonitorAndRejectedPostsLeaveNoReservation() {
        RecordingEvidence.onSystemReady();
        queue.idle();
        queue.rejectWatchdog = true;
        RecordingEvidence.monitorAvailable(monitor);
        queue.idle();
        queue.rejectWatchdog = false;
        queue.rejectWorker = true;
        RecordingEvidence.onSystemReady();
        queue.idle();
        queue.rejectWorker = false;
        RecordingEvidence.onSystemReady();
        queue.workers.remove().run();
        assertSame(monitor, RecordingEvidence.clientIdentity(7));
        queue.idle();
    }

    @Test public void reloadCancelsQueuedWorkAndLateCallbacksCannotConsumeNewSlot() {
        RecordingEvidence.monitorAvailable(monitor);
        RecordingEvidence.stopForHotReload();
        queue.idle();
        start();
        RecordingEvidence.monitorAvailable(monitor);
        Runnable late = queue.watchdogs.element();
        Object replacement = new Object();
        queue.duringRead = () -> {
            RecordingEvidence.stopForHotReload();
            start();
            RecordingEvidence.monitorAvailable(replacement);
        };
        queue.workers.remove().run();
        late.run();
        RecordingEvidence.onSystemReady();
        assertNull(RecordingEvidence.clientIdentity(7));
        assertEquals(1, queue.workers.size());
        assertEquals(1, queue.watchdogs.size());
        queue.workers.remove().run();
        assertSame(replacement, RecordingEvidence.clientIdentity(7));
        queue.idle();
    }
}
