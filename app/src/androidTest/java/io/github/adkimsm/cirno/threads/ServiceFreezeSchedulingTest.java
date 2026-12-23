package io.github.adkimsm.cirno.threads;

import android.content.pm.ApplicationInfo;
import android.os.Binder;
import android.os.SystemClock;

import androidx.test.ext.junit.runners.AndroidJUnit4;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import io.github.adkimsm.cirno.entity.AppRecord;
import io.github.adkimsm.cirno.services.AppService;
import io.github.adkimsm.cirno.services.FreezerService;
import io.github.adkimsm.cirno.services.ProcessService;

import static org.junit.Assert.*;

/** Exercises the real freezer queue; visibility prevents any cgroup writes. */
@RunWith(AndroidJUnit4.class)
public class ServiceFreezeSchedulingTest {
    private AppRecord record;

    @Before public void setUp() {
        ApplicationInfo app = new ApplicationInfo();
        app.packageName = "io.github.adkimsm.cirno.probe.serviceFreeze";
        app.uid = 10001;
        record = new AppRecord(app);
        record.getAppState().addActivity(new Binder());
    }

    @After public void tearDown() {
        FreezerHandler.cancelNotificationWait(record.getAppState());
        FreezerHandler.removeAppMessage(record);
    }

    private void onFreezer(Runnable action) throws InterruptedException {
        CountDownLatch done = new CountDownLatch(1);
        AtomicReference<Throwable> failure = new AtomicReference<>();
        assertTrue(FreezerHandler.handler.post(() -> {
            try { action.run(); }
            catch (Throwable error) { failure.set(error); }
            finally { done.countDown(); }
        }));
        assertTrue(done.await(5, TimeUnit.SECONDS));
        if (failure.get() != null) throw new AssertionError(failure.get());
    }

    @Test public void completionPreservesOriginalPendingDelay() throws InterruptedException {
        onFreezer(() -> {
            FreezerHandler.sendTemporaryFreezeMessage(record, 60_000);
            FreezerHandler.sendServiceExecutionEndedFreezeMessage(record);
        });
        assertTrue(FreezerHandler.handler.hasMessages(0, record));
        // This marker was queued after completion. An immediate replacement would run first.
        onFreezer(() -> {});
        assertTrue(FreezerHandler.handler.hasMessages(0, record));
    }

    @Test public void completionOfDeferredExecutionReplacesLongRetryImmediately() throws InterruptedException {
        onFreezer(() -> {
            FreezerHandler.sendTemporaryFreezeMessage(record, 60_000);
            record.setServiceFreezeDeferred(true);
            FreezerHandler.sendServiceExecutionEndedFreezeMessage(record);
        });
        onFreezer(() -> {});
        assertFalse(record.isServiceFreezeDeferred());
        assertFalse(FreezerHandler.handler.hasMessages(0, record));
    }

    @Test public void completionDoesNotRestartAnAlreadyReadyFreeze() throws InterruptedException {
        onFreezer(() -> {
            FreezerHandler.sendTemporaryFreezeMessage(record, 0);
            FreezerHandler.sendServiceExecutionEndedFreezeMessage(record);
        });
        onFreezer(() -> {});
        assertFalse(FreezerHandler.handler.hasMessages(0, record));
    }

    @Test public void repeatedCompletionDoesNotPostponeImmediateRetry() throws InterruptedException {
        AtomicBoolean pending = new AtomicBoolean();
        onFreezer(() -> {
            record.setServiceFreezeDeferred(true);
            FreezerHandler.sendServiceExecutionEndedFreezeMessage(record);
            FreezerHandler.sendServiceExecutionEndedFreezeMessage(record);
            pending.set(FreezerHandler.handler.hasMessages(0, record));
        });
        assertTrue(pending.get());
        onFreezer(() -> {});
        assertFalse(FreezerHandler.handler.hasMessages(0, record));
    }

    @Test public void endingLocationReplacesOnlyTheLongLocationRetry() throws InterruptedException {
        onFreezer(() -> {
            FreezerHandler.sendLocationFreezeMessage(record, 60_000);
            FreezerHandler.sendFreezeMessage(record);
            FreezerHandler.sendTemporaryFreezeMessageIfAbsent(record, 0);
            FreezerHandler.sendServiceExecutionEndedFreezeMessage(record);
            assertTrue(FreezerHandler.handler.hasMessages(FreezerHandler.LOCATION_FREEZE, record));
            assertFalse(FreezerHandler.handler.hasMessages(0, record));

            FreezerHandler.sendLocationEndedFreezeMessage(record);
            assertFalse(FreezerHandler.handler.hasMessages(FreezerHandler.LOCATION_FREEZE, record));
            assertTrue(FreezerHandler.handler.hasMessages(0, record));
            assertFalse(record.getAppState().hasLaterTemporaryFreeze(SystemClock.uptimeMillis(), 0));
        });
        onFreezer(() -> assertTrue(FreezerHandler.handler.hasMessages(0, record)));
    }

    @Test public void endingLocationPreservesAnEarlierRetry() throws InterruptedException {
        onFreezer(() -> {
            FreezerHandler.sendLocationFreezeMessage(record, FreezerHandler.getFreezeDelayMs() / 2);
            FreezerHandler.sendLocationEndedFreezeMessage(record);
            assertTrue(FreezerHandler.handler.hasMessages(FreezerHandler.LOCATION_FREEZE, record));

            FreezerHandler.sendLocationFreezeMessage(record, 0);
            FreezerHandler.sendLocationEndedFreezeMessage(record);
            assertTrue(FreezerHandler.handler.hasMessages(FreezerHandler.LOCATION_FREEZE, record));
        });
        onFreezer(() -> {
            assertFalse(FreezerHandler.handler.hasMessages(FreezerHandler.LOCATION_FREEZE, record));
            assertFalse(FreezerHandler.handler.hasMessages(0, record));
        });
    }

    @Test public void endingLocationPreservesAnUnrelatedTemporaryProtection() throws InterruptedException {
        onFreezer(() -> {
            FreezerHandler.sendLocationFreezeMessage(record, 60_000);
            FreezerHandler.sendTemporaryFreezeMessage(record, 90_000);
            FreezerHandler.sendLocationEndedFreezeMessage(record);
            assertTrue(FreezerHandler.handler.hasMessages(0, record));
            assertTrue(record.getAppState().hasLaterTemporaryFreeze(SystemClock.uptimeMillis(), 60_000));
        });
    }

    @Test public void temporaryWakeupSurvivesLocationStartAndEarlyEnd() throws InterruptedException {
        onFreezer(() -> {
            FreezerHandler.sendTemporaryFreezeMessage(record, 30_000);
            FreezerHandler.sendLocationFreezeMessage(record, 60_000);
            FreezerHandler.sendLocationEndedFreezeMessage(record);
            assertTrue(FreezerHandler.handler.hasMessages(0, record));
            long now = SystemClock.uptimeMillis();
            assertTrue(record.getAppState().hasLaterTemporaryFreeze(now, 20_000));
            assertFalse(record.getAppState().hasLaterTemporaryFreeze(now, 30_000));
        });
    }

    @Test public void endingLocationKeepsPendingAudioStop() throws InterruptedException {
        AtomicBoolean stopped = new AtomicBoolean();
        onFreezer(() -> {
            assertTrue(FreezerHandler.postAudioStop(record, record.getAppState(), () -> stopped.set(true), 0));
            FreezerHandler.sendLocationEndedFreezeMessage(record);
        });
        onFreezer(() -> assertTrue(stopped.get()));
    }

    @SuppressWarnings("unchecked")
    @Test public void lastProcessExitWithoutAudioClearsRetriesBeforeRestart() throws Exception {
        var field = AppService.class.getDeclaredField("APP_RECORD_MAP");
        field.setAccessible(true);
        var records = (Map<Integer, Map<String, AppRecord>>) field.get(null);
        var owners = records.computeIfAbsent(record.getUserId(), ignored -> new ConcurrentHashMap<>());
        String name = record.getPackageName();
        class SystemProcess {
            int userId = record.getUserId();
            int uid = record.getUid();
            int mPid;
            ApplicationInfo info = record.getApplicationInfo();
            String processName;
            SystemProcess(String processName) { this.processName = processName; }
        }
        assertNull(owners.putIfAbsent(name, record));
        try {
            onFreezer(() -> {
                assertNotNull(ProcessService.addProcessRecord(new SystemProcess(name)));
                assertNotNull(ProcessService.addProcessRecord(new SystemProcess(name + ":remote")));
                FreezerHandler.sendLocationFreezeMessage(record, 60_000);
                ProcessService.removeProcessRecord(name + ":remote", record.getUid());
                assertTrue(FreezerHandler.handler.hasMessages(FreezerHandler.LOCATION_FREEZE, record));
                assertSame(record, ProcessService.removeProcessRecord(name, record.getUid()));
                assertFalse(FreezerHandler.handler.hasMessages(FreezerHandler.LOCATION_FREEZE, record));

                record.getAppState().addActivity(new Binder());
                assertSame(record, ProcessService.addProcessRecord(new SystemProcess(name)).getAppRecord());
                assertTrue(FreezerHandler.handler.hasMessages(0, record));
                ProcessService.removeProcessRecord(name, record.getUid());
                assertFalse(FreezerHandler.handler.hasMessages(0, record));
            });
        } finally {
            ProcessService.removeProcessRecord(name + ":remote", record.getUid());
            ProcessService.removeProcessRecord(name, record.getUid());
            owners.remove(name, record);
        }
    }

    @Test public void dequeuedFreezeCannotClearNewServiceDeferral() throws InterruptedException {
        var previous = record.getAppState();
        record.reset();
        record.getAppState().addActivity(new Binder());
        record.setServiceFreezeDeferred(true);
        onFreezer(() -> FreezerService.freezer(record, previous));
        assertTrue(record.isServiceFreezeDeferred());
        onFreezer(() -> FreezerService.freezer(record));
        assertFalse(record.isServiceFreezeDeferred());
    }

    @Test public void repeatedPushReplacesTimeoutAndNotificationCompletesOnce() throws InterruptedException {
        onFreezer(() -> {
            record.reset();
            var state = record.getAppState();
            FreezerHandler.waitForNotification(record, state, 60_000);
            Runnable first = state.getNotificationTimeout();
            FreezerHandler.waitForNotification(record, state, 60_000);
            Runnable second = state.getNotificationTimeout();
            assertFalse(Handlers.notification.hasCallbacks(first));
            first.run();
            assertSame(second, state.getNotificationTimeout());
            assertFalse(FreezerHandler.handler.hasMessages(0, record));
            FreezerHandler.notificationReceived(record);
            assertFalse(state.isWaitingNotification());
            assertFalse(Handlers.notification.hasCallbacks(second));
            assertTrue(FreezerHandler.handler.hasMessages(0, record));
            FreezerHandler.removeAppMessage(record);
            second.run();
            assertFalse(FreezerHandler.handler.hasMessages(0, record));
        });
    }

    @Test public void notificationTimeoutEndsWaitButRespectsLongerTemporaryWakeup() throws InterruptedException {
        onFreezer(() -> {
            record.reset();
            var state = record.getAppState();
            FreezerHandler.waitForNotification(record, state, 60_000);
            FreezerHandler.sendTemporaryFreezeMessage(record, 90_000);
            state.getNotificationTimeout().run();
            assertFalse(state.isWaitingNotification());
            assertTrue(state.hasLaterTemporaryFreeze(SystemClock.uptimeMillis(), 60_000));
        });
    }

    @Test public void oldNotificationCompletionCannotRestartNewCountdown() throws InterruptedException {
        onFreezer(() -> {
            record.reset();
            var oldState = record.getAppState();
            FreezerHandler.waitForNotification(record, oldState, 60_000);
            Runnable old = oldState.getNotificationTimeout();
            FreezerHandler.cancelNotificationWait(oldState);
            record.reset();
            record.getAppState().addActivity(new Binder());
            FreezerHandler.sendTemporaryFreezeMessage(record, 60_000);
            old.run();
            assertFalse(record.getAppState().isWaitingNotification());
            assertTrue(FreezerHandler.handler.hasMessages(0, record));
            assertTrue(record.getAppState().hasLaterTemporaryFreeze(SystemClock.uptimeMillis(), 30_000));
        });
    }

    @Test public void thawAndResetClearDeferredExecutionState() {
        record.setServiceFreezeDeferred(true);
        FreezerService.thaw(record);
        assertFalse(record.isServiceFreezeDeferred());
        record.setServiceFreezeDeferred(true);
        record.reset();
        assertFalse(record.isServiceFreezeDeferred());
    }
}
