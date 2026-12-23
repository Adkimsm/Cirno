package io.github.adkimsm.cirno.services;

import org.junit.Test;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class LocationScanSchedulingTest {
    private static final class Queue implements LocationEvidence.ScanGate.Scheduler {
        private final ArrayDeque<Runnable> workers = new ArrayDeque<>();
        private final List<Timer> timers = new ArrayList<>();
        private long now;
        private boolean rejectWorker;
        private boolean rejectWatchdog;

        @Override public boolean postWorker(Runnable task) {
            if (rejectWorker) {
                rejectWorker = false;
                return false;
            }
            workers.add(task);
            return true;
        }

        @Override public boolean postWatchdog(Runnable task, long delayMs) {
            assertEquals(LocationRegistrationIndex.UNKNOWN_MS, delayMs);
            if (rejectWatchdog) {
                rejectWatchdog = false;
                return false;
            }
            timers.add(new Timer(task, now + delayMs));
            return true;
        }

        @Override public void cancelWatchdog(Runnable task) {
            timers.removeIf(timer -> timer.task == task);
        }

        void advance(long time) {
            now = time;
            for (Timer timer : new ArrayList<>(timers)) {
                if (timer.deadline <= now && timers.remove(timer)) timer.task.run();
            }
        }

        private record Timer(Runnable task, long deadline) {}
    }

    private static final class Scenario {
        final Queue queue = new Queue();
        final LocationEvidence.ScanGate gate = new LocationEvidence.ScanGate(queue);
        final LocationRegistrationIndex index = new LocationRegistrationIndex();
        final List<Integer> published = new ArrayList<>();
        final ArrayDeque<Runnable> retryReads = new ArrayDeque<>();
        long generation = 1;
        long revision;
        long serial;

        void request(boolean retry, Runnable duringRead) {
            long expected = generation;
            long token = ++serial;
            assertTrue(gate.schedule(expected, token,
                    queue.now + LocationRegistrationIndex.UNKNOWN_MS, retry, () -> {
                        long capturedRevision = revision;
                        boolean valid = gate.valid(expected, token, queue.now);
                        if (valid && duringRead != null) duringRead.run();
                        valid &= gate.valid(expected, token, queue.now);
                        if (!valid) expire(expected, token);
                        valid &= expected == generation;
                        boolean raced = capturedRevision != revision;
                        if (valid && !raced) {
                            index.clearUnknown();
                            published.add((int) revision);
                        }
                        if (gate.finish(expected, token, true, valid && raced))
                            request(true, retryReads.poll());
                    }, () -> expire(expected, token)));
        }

        void expire(long expected, long token) {
            if (gate.expire(expected, token))
                index.markAllUnknown(gate.unknownSince());
        }

        void event() {
            revision++;
            gate.requestFollowUp();
        }

        void reload() {
            generation++;
            gate.requestReloadFollowUp();
        }

        boolean trusted() { return !index.isUnknown(-1); }
    }

    @Test public void queuedTimeoutDropsLateResultAndRunsOneFollowUpAfterWorkerExit() {
        Scenario scenario = new Scenario();
        scenario.request(false, null);

        scenario.queue.advance(LocationRegistrationIndex.UNKNOWN_MS);
        assertTrue(scenario.index.isUnknown(-1));
        assertFalse(scenario.trusted());
        scenario.event();
        assertEquals(1, scenario.queue.workers.size());
        assertTrue(scenario.published.isEmpty());

        scenario.queue.workers.remove().run();
        assertEquals(1, scenario.queue.workers.size());
        assertTrue(scenario.published.isEmpty());
        scenario.queue.workers.remove().run();
        assertEquals(List.of(1), scenario.published);
        assertFalse(scenario.index.isUnknown(-1));
        assertTrue(scenario.trusted());
        assertTrue(scenario.queue.workers.isEmpty());
        assertTrue(scenario.queue.timers.isEmpty());
    }

    @Test public void eventDuringSnapshotInvalidatesVersionAndGetsOneFreshPass() {
        Scenario scenario = new Scenario();
        scenario.index.markAllUnknown(0);
        scenario.request(false, scenario::event);

        scenario.queue.workers.remove().run();
        assertTrue(scenario.published.isEmpty());
        assertFalse(scenario.trusted());
        assertEquals(1, scenario.queue.workers.size());
        scenario.queue.workers.remove().run();
        assertEquals(List.of(1), scenario.published);
        assertTrue(scenario.queue.workers.isEmpty());
    }

    @Test public void timeoutDuringReadInvalidatesTheResultEvenBeforeWatchdogDispatch() {
        Scenario scenario = new Scenario();
        scenario.request(false, () -> scenario.queue.advance(LocationRegistrationIndex.UNKNOWN_MS));

        scenario.queue.workers.remove().run();
        assertTrue(scenario.published.isEmpty());
        assertEquals(1, scenario.queue.workers.size());
        scenario.queue.workers.remove().run();
        assertEquals(List.of(0), scenario.published);
    }

    @Test public void racedRetryAfterTimeoutRecoversWithoutAnotherEvent() {
        Scenario scenario = new Scenario();
        scenario.retryReads.add(() -> {
            scenario.event();
            scenario.event();
            assertTrue(scenario.queue.workers.isEmpty());
            assertTrue(scenario.gate.active());
        });
        scenario.request(false, null);
        scenario.queue.advance(LocationRegistrationIndex.UNKNOWN_MS);
        scenario.queue.workers.remove().run();
        scenario.queue.workers.remove().run();
        assertTrue(scenario.published.isEmpty());
        assertFalse(scenario.trusted());
        assertEquals(1, scenario.queue.workers.size());
        assertEquals(1, scenario.queue.timers.size());

        scenario.queue.workers.remove().run();
        assertEquals(List.of(2), scenario.published);
        assertTrue(scenario.trusted());
        assertTrue(scenario.queue.workers.isEmpty());
        assertTrue(scenario.queue.timers.isEmpty());
    }

    @Test public void repeatedRevisionChangesCannotExtendTheExtraPass() {
        Scenario scenario = new Scenario();
        scenario.retryReads.add(() -> scenario.revision++);
        scenario.retryReads.add(scenario::event);
        scenario.request(false, null);
        scenario.queue.advance(LocationRegistrationIndex.UNKNOWN_MS);
        for (int i = 0; i < 3; i++) {
            assertEquals(1, scenario.queue.workers.size());
            scenario.queue.workers.remove().run();
        }
        assertTrue(scenario.published.isEmpty());
        assertFalse(scenario.trusted());
        assertTrue(scenario.queue.workers.isEmpty());
        assertTrue(scenario.queue.timers.isEmpty());
    }

    @Test public void timedOutFollowUpDoesNotCreateAnUnboundedRetryChain() {
        Scenario scenario = new Scenario();
        scenario.request(false, null);
        scenario.queue.advance(LocationRegistrationIndex.UNKNOWN_MS);
        scenario.queue.workers.remove().run();
        assertEquals(1, scenario.queue.workers.size());

        scenario.queue.advance(2 * LocationRegistrationIndex.UNKNOWN_MS);
        scenario.event();
        assertTrue(scenario.index.isUnknown(-1));
        scenario.queue.workers.remove().run();
        assertTrue(scenario.queue.workers.isEmpty());
        assertTrue(scenario.queue.timers.isEmpty());
        assertTrue(scenario.published.isEmpty());
        assertTrue(scenario.index.isUnknown(-1));
        assertFalse(scenario.trusted());
    }

    @Test public void failedPostAndReloadCannotStrandOrOverlapWorkerSlot() {
        Scenario scenario = new Scenario();
        scenario.queue.rejectWorker = true;
        assertFalse(scenario.gate.schedule(1, 1, LocationRegistrationIndex.UNKNOWN_MS,
                false, () -> {}, () -> {}));
        assertTrue(scenario.queue.timers.isEmpty());

        scenario.queue.rejectWatchdog = true;
        assertFalse(scenario.gate.schedule(1, 2, LocationRegistrationIndex.UNKNOWN_MS,
                false, () -> {}, () -> {}));
        assertTrue(scenario.queue.workers.isEmpty());
        assertTrue(scenario.queue.timers.isEmpty());

        scenario.request(false, null);
        scenario.reload();
        scenario.event();
        assertEquals(1, scenario.queue.workers.size());
        scenario.queue.workers.remove().run();
        assertEquals(1, scenario.queue.workers.size());
        assertTrue(scenario.published.isEmpty());
        scenario.queue.workers.remove().run();
        assertEquals(List.of(1), scenario.published);
        assertTrue(scenario.queue.workers.isEmpty());
    }
}
