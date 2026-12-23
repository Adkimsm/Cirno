package io.github.adkimsm.cirno.services;

import org.junit.After;
import org.junit.Test;

import java.lang.reflect.Field;
import java.util.Map;

import static org.junit.Assert.*;

public class MediaProtectionLeaseTest {
    @After public void clear() {
        BackgroundStartProtection.clear();
    }

    private BackgroundStartProtection.Lease acquire(String pkg, int user, long epoch, long now) {
        return BackgroundStartProtection.acquireAt(pkg, user, null, null, epoch,
                BackgroundStartProtection.Kind.MEDIA, now);
    }

    private int size() throws Exception {
        Field entries = BackgroundStartProtection.class.getDeclaredField("ENTRIES");
        entries.setAccessible(true);
        return ((Map<?, ?>) entries.get(null)).size();
    }

    @Test public void oldFailureCannotCancelNewControlProtection() throws Exception {
        long epoch = BackgroundStartRuntime.beginInstallation();
        var old = acquire("owner", 0, epoch, 100);
        var current = acquire("owner", 0, epoch, 200);
        assertEquals(3100, old.expiresAt());
        assertEquals(3200, current.expiresAt());
        BackgroundStartProtection.cancel(old);
        assertEquals(1, size());
        BackgroundStartProtection.cancel(current);
        assertEquals(0, size());
    }

    @Test public void boundedTableDoesNotEvictLiveOperationsAndExpiryReclaimsCapacity() throws Exception {
        long epoch = BackgroundStartRuntime.beginInstallation();
        for (int i = 0; i < 256; i++)
            assertNotNull(acquire("owner." + i, 0, epoch, 100));
        assertNull(acquire("overflow", 0, epoch, 100));
        assertNotNull(acquire("owner.0", 0, epoch, 100));
        assertEquals(256, size());
        assertNotNull(acquire("next", 0, epoch, 3100));
        assertEquals(1, size());
    }

    @Test public void epochAndUserAreIndependentAndStopCleanupIsIdempotent() throws Exception {
        long epoch = BackgroundStartRuntime.beginInstallation();
        assertNotNull(acquire("owner", 0, epoch, 100));
        assertNotNull(acquire("owner", 10, epoch, 100));
        assertEquals(2, size());
        long next = BackgroundStartRuntime.beginInstallation();
        assertNull(acquire("stale", 0, epoch, 100));
        assertNotNull(acquire("owner", 0, next, 100));
        assertEquals(1, size());
        BackgroundStartProtection.clear();
        BackgroundStartProtection.clear();
        assertEquals(0, size());
    }

    @Test public void packageReplacementInvalidatesOnlyMatchingOwnerAndUser() {
        long epoch = BackgroundStartRuntime.beginInstallation();
        var replaced = acquire("owner", 10, epoch, 100);
        var otherUser = acquire("owner", 0, epoch, 100);
        var otherPackage = acquire("other", 10, epoch, 100);
        BackgroundStartProtection.invalidateOwner("owner", 10, -1);
        assertFalse(BackgroundStartProtection.cancel(replaced));
        assertTrue(BackgroundStartProtection.cancel(otherUser));
        assertTrue(BackgroundStartProtection.cancel(otherPackage));
    }

    private BackgroundStartProtection.Lease operation(String pkg, long epoch, long now) throws Exception {
        var method = BackgroundStartProtection.class.getDeclaredMethod("acquireAt", String.class, int.class, int.class,
                io.github.adkimsm.cirno.entity.AppRecord.class, io.github.adkimsm.cirno.entity.AppState.class, long.class,
                BackgroundStartProtection.Kind.class, long.class, boolean.class);
        method.setAccessible(true);
        return (BackgroundStartProtection.Lease) method.invoke(null, pkg, 0, 10001, null, null, epoch,
                BackgroundStartProtection.Kind.SERVICE, now, true);
    }

    @Test public void concurrentUserOperationsKeepIndependentLeasesForTheSameOwner() throws Exception {
        long epoch = BackgroundStartRuntime.beginInstallation();
        var first = operation("owner", epoch, 100);
        var second = operation("owner", epoch, 200);
        assertEquals(2, size());
        assertTrue(BackgroundStartProtection.isOperationCurrent(first));
        assertTrue(BackgroundStartProtection.isOperationCurrent(second));
        assertTrue(BackgroundStartProtection.cancel(first));
        assertFalse(BackgroundStartProtection.isOperationCurrent(first));
        assertTrue(BackgroundStartProtection.isOperationCurrent(second));
        assertEquals(1, size());
    }

    @Test public void shorterFreezeProtectionExpiryDoesNotExtendOrRevokeOperationWindow() throws Exception {
        long epoch = BackgroundStartRuntime.beginInstallation();
        var first = operation("owner", epoch, 100);
        assertEquals(3100, first.expiresAt());
        assertNotNull(operation("next", epoch, 3100)); // Prunes the first protection.
        assertEquals(1, size());
        assertTrue(BackgroundStartProtection.isOperationCurrent(first)); // Claim owns its separate 5s cutoff.
        BackgroundStartProtection.cancel(first);
        assertFalse(BackgroundStartProtection.isOperationCurrent(first));
        BackgroundStartRuntime.beginInstallation();
        assertFalse(BackgroundStartProtection.isOperationCurrent(first));
    }

    @Test public void independentOperationsCannotBypassGlobalProtectionCapacity() throws Exception {
        long epoch = BackgroundStartRuntime.beginInstallation();
        for (int i = 0; i < 256; i++) assertNotNull(operation("owner", epoch, 100));
        assertNull(operation("owner", epoch, 100));
        assertEquals(256, size());
        BackgroundStartProtection.clear();
        assertNotNull(operation("owner", epoch, 100));
    }
}
