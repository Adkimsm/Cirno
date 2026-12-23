package io.github.adkimsm.cirno.services;

import android.content.pm.ApplicationInfo;
import android.os.SystemClock;

import androidx.test.ext.junit.runners.AndroidJUnit4;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.lang.reflect.Field;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import io.github.adkimsm.cirno.entity.AppRecord;
import io.github.adkimsm.cirno.entity.AppState;

import static org.junit.Assert.*;

/** Exercises real Android identity and clocks; no cgroup operations or hooks are installed. */
@RunWith(AndroidJUnit4.class)
public class BackgroundStartProtectionTest {
    private static final String PACKAGE = "io.github.adkimsm.cirno.probe.lifecycle";
    private long epoch;
    private AppRecord record;
    private Map<String, AppRecord> owners;

    @Before @SuppressWarnings("unchecked") public void setUp() throws Exception {
        epoch = BackgroundStartRuntime.beginInstallation();
        ApplicationInfo app = new ApplicationInfo();
        app.packageName = PACKAGE;
        app.uid = 10001;
        record = new AppRecord(app);
        Field field = AppService.class.getDeclaredField("APP_RECORD_MAP");
        field.setAccessible(true);
        Map<Integer, Map<String, AppRecord>> records = (Map<Integer, Map<String, AppRecord>>) field.get(null);
        owners = records.computeIfAbsent(record.getUserId(), ignored -> new ConcurrentHashMap<>());
        owners.put(PACKAGE, record);
    }

    @After public void tearDown() {
        BackgroundStartProtection.clear();
        if (owners != null) owners.remove(PACKAGE);
        BackgroundStartRuntime.markStopped(BackgroundStartRuntime.beginStopping());
    }

    private BackgroundStartProtection.Lease acquire(AppRecord owner, BackgroundStartProtection.Kind kind) {
        return BackgroundStartProtection.acquireForUid(PACKAGE, record.getUserId(), record.getUid(), owner,
                owner == null ? null : owner.getAppState(), epoch, kind);
    }

    @Test public void visibilityEndsOnlyActivityProtectionAndDoesNotInvalidateItsOperation() {
        var activity = acquire(record, BackgroundStartProtection.Kind.ACTIVITY);
        assertTrue(protectedNow());
        BackgroundStartProtection.onActivityVisible(record, record.getAppState());
        assertFalse(protectedNow());
        assertTrue(BackgroundStartProtection.isOperationCurrent(activity));
        var service = acquire(record, BackgroundStartProtection.Kind.SERVICE);
        BackgroundStartProtection.onActivityVisible(record, record.getAppState());
        assertTrue(protectedNow());
        assertTrue(BackgroundStartProtection.cancel(service));
        assertFalse(protectedNow());
    }

    @Test public void wrongStateAndEqualReplacementCannotEndCurrentProtection() {
        var activity = acquire(record, BackgroundStartProtection.Kind.ACTIVITY);
        BackgroundStartProtection.onActivityVisible(record, new AppState());
        var equal = new AppRecord(record.getApplicationInfo());
        assertEquals(record, equal);
        BackgroundStartProtection.onActivityVisible(equal, equal.getAppState());
        assertTrue(protectedNow());
        assertTrue(BackgroundStartProtection.isOperationCurrent(activity));
        owners.put(PACKAGE, equal);
        assertFalse(BackgroundStartProtection.isOperationCurrent(activity));
    }

    @Test public void coldLeaseAttachesActualOwnerAndCannotFollowResetOrNewInstance() {
        var cold = acquire(null, BackgroundStartProtection.Kind.ACTIVITY);
        BackgroundStartProtection.attach(PACKAGE, record.getUserId(), record);
        assertSame(record, cold.currentRecord());
        assertTrue(protectedNow());
        assertTrue(BackgroundStartProtection.isOperationCurrent(cold));
        record.reset();
        assertFalse(protectedNow());
        assertFalse(BackgroundStartProtection.isOperationCurrent(cold));
    }

    @Test public void processDeathInvalidatesOnlyItsExactRecordAndState() {
        var first = acquire(record, BackgroundStartProtection.Kind.ACTIVITY);
        var second = acquire(record, BackgroundStartProtection.Kind.ACTIVITY);
        BackgroundStartProtection.onLastProcessRemoved(new AppRecord(record.getApplicationInfo()), record.getAppState());
        assertTrue(BackgroundStartProtection.isOperationCurrent(first));
        assertTrue(BackgroundStartProtection.cancel(first));
        assertTrue(BackgroundStartProtection.isOperationCurrent(second));
        BackgroundStartProtection.onLastProcessRemoved(record, record.getAppState());
        assertFalse(BackgroundStartProtection.isOperationCurrent(second));
        assertFalse(protectedNow());
    }

    @Test public void callerDeadlineCannotBeExtendedToDefaultMediaWindow() {
        long deadline = SystemClock.elapsedRealtime() + 500;
        var lease = BackgroundStartProtection.acquireUntil(PACKAGE, record.getUserId(), record.getUid(), record,
                record.getAppState(), epoch, BackgroundStartProtection.Kind.MEDIA, deadline);
        assertNotNull(lease);
        assertEquals(deadline, lease.expiresAt());
        assertNull(BackgroundStartProtection.acquireUntil(PACKAGE, record.getUserId(), record.getUid(), record,
                record.getAppState(), epoch, BackgroundStartProtection.Kind.MEDIA, SystemClock.elapsedRealtime()));
    }

    private boolean protectedNow() {
        return BackgroundStartProtection.remainingMs(PACKAGE, record.getUserId(), record, record.getAppState(), epoch) > 0;
    }
}
