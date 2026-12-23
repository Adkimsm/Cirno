package io.github.adkimsm.cirno.log;

import org.junit.Test;

import static org.junit.Assert.*;

public class DiagnosticLimiterTest {
    @Test public void firstFailureIsLoggedEvenDuringEarlyBoot() {
        assertTrue(new DiagnosticLimiter().allow("snapshot", 0));
    }

    @Test public void eventsHaveIndependentWindowsAndSuppressionDoesNotExtendThem() {
        var limiter = new DiagnosticLimiter();
        assertTrue(limiter.allow("capture", 100));
        assertFalse(limiter.allow("capture", 101));
        assertTrue(limiter.allow("snapshot", 101));
        assertFalse(limiter.allow("capture", 5_099));
        assertTrue(limiter.allow("capture", 5_100));
    }

    @Test public void capacityEvictsLeastRecentlyUsedEvent() {
        var limiter = new DiagnosticLimiter();
        for (int i = 0; i < 64; i++) assertTrue(limiter.allow("event" + i, 100));
        assertFalse(limiter.allow("event0", 101));
        assertTrue(limiter.allow("overflow", 101));
        assertFalse(limiter.allow("event0", 102));
        assertTrue(limiter.allow("event1", 102));
    }

    @Test public void clockResetDoesNotSuppressFailuresIndefinitely() {
        var limiter = new DiagnosticLimiter();
        assertTrue(limiter.allow("snapshot", 10_000));
        assertTrue(limiter.allow("snapshot", 0));
    }
}
