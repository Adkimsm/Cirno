package nep.timeline.cirno.threads;

import android.content.pm.ApplicationInfo;
import android.os.Binder;

import androidx.test.ext.junit.runners.AndroidJUnit4;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import nep.timeline.cirno.entity.AppRecord;
import nep.timeline.cirno.services.FreezerService;

import static org.junit.Assert.*;

/** Exercises the real freezer queue; visibility prevents any cgroup writes. */
@RunWith(AndroidJUnit4.class)
public class ServiceFreezeSchedulingTest {
    private AppRecord record;

    @Before public void setUp() {
        ApplicationInfo app = new ApplicationInfo();
        app.packageName = "nep.timeline.cirno.probe.serviceFreeze";
        app.uid = 10001;
        record = new AppRecord(app);
        record.getAppState().addActivity(new Binder());
    }

    @After public void tearDown() {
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

    @Test public void thawAndResetClearDeferredExecutionState() {
        record.setServiceFreezeDeferred(true);
        FreezerService.thaw(record);
        assertFalse(record.isServiceFreezeDeferred());
        record.setServiceFreezeDeferred(true);
        record.reset();
        assertFalse(record.isServiceFreezeDeferred());
    }
}
