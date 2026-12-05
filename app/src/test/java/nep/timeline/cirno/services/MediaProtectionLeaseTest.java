package nep.timeline.cirno.services;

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
}
