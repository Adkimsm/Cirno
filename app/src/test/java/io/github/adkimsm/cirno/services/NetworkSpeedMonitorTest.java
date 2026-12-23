package io.github.adkimsm.cirno.services;

import org.junit.Test;

import static org.junit.Assert.*;

public class NetworkSpeedMonitorTest {
    @Test public void transientFailureKeepsElapsedIntervalAndCounterResetCannotGoNegative() {
        var rate = new NetworkSpeedMonitor.Rate();
        assertNull(rate.update(500, 250, 1000));
        assertEquals(1000, rate.failed());
        assertArrayEquals(new long[]{150, 0}, rate.update(800, 10, 3000));
        assertArrayEquals(new long[]{20, 30}, rate.update(820, 40, 4000));
    }

    @Test public void prolongedFailureBacksOffAndRecoveryStartsWithFreshCounters() {
        var rate = new NetworkSpeedMonitor.Rate();
        rate.update(0, 0, 1000);
        assertEquals(1000, rate.failed());
        assertEquals(2000, rate.failed());
        for (int i = 0; i < 100; i++) rate.failed();
        assertEquals(30000, rate.failed());
        assertNull(rate.update(1000000, 0, 3000000));
        assertArrayEquals(new long[]{0, 0}, rate.update(1000000, 0, 3001000));
        assertEquals(1000, rate.failed());
    }
}
