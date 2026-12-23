package io.github.adkimsm.cirno.services;

import org.junit.Test;

import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.*;

public class LocationRequestScopeTest {
    @Test public void nestedContextRestoresOriginalCallerAndAlwaysClears() {
        Object listener = new Object();
        try (var outer = new LocationRequestScope(10001, 123, listener)) {
            assertSame(outer, LocationRequestScope.current());
            try (var inner = new LocationRequestScope(10002, 456, new Object())) {
                assertSame(inner, LocationRequestScope.current());
            }
            assertSame(outer, LocationRequestScope.current());
            assertSame(listener, outer.listener);
            assertEquals(10001, outer.uid);
            assertEquals(123, outer.pid);
        }
        assertNull(LocationRequestScope.current());
    }

    @Test public void contextCannotLeakBetweenThreads() throws Exception {
        AtomicReference<LocationRequestScope> seen = new AtomicReference<>();
        try (var ignored = new LocationRequestScope(1, 2, new Object())) {
            Thread thread = new Thread(() -> seen.set(LocationRequestScope.current()));
            thread.start();
            thread.join();
            assertNull(seen.get());
        }
    }
}
