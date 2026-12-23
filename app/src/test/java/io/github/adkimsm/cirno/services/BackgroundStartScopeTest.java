package io.github.adkimsm.cirno.services;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;

public class BackgroundStartScopeTest {
    @Test
    public void nestedScopesRestoreOuterRequestAndClearThreadLocal() {
        Object operation = new Object();
        try (BackgroundStartScope outer = BackgroundStartScope.open(10001, 21,
                "app.outer", 0, null, null, operation)) {
            assertSame(outer, BackgroundStartScope.current());
            try (BackgroundStartScope inner = BackgroundStartScope.open(10002, 22,
                    "app.inner", 10, null, false, null)) {
                assertSame(inner, BackgroundStartScope.current());
                assertEquals("app.inner", inner.targetPackage());
                assertEquals(10, inner.targetUserId());
            }
            assertSame(outer, BackgroundStartScope.current());
            assertSame(operation, outer.operationIdentity());
        }
        assertNull(BackgroundStartScope.current());
    }

    @Test
    public void installationAndStopInvalidatePriorEpoch() {
        long installing = BackgroundStartRuntime.beginInstallation();
        assertEquals(BackgroundStartRuntime.State.INSTALLING, BackgroundStartRuntime.currentState());
        if (!BackgroundStartRuntime.markReady(installing))
            throw new AssertionError("current installation should become ready");
        long stopping = BackgroundStartRuntime.beginStopping();
        assertEquals(BackgroundStartRuntime.State.STOPPING, BackgroundStartRuntime.currentState());
        assertEquals(false, BackgroundStartRuntime.isReady(installing));
        BackgroundStartRuntime.markStopped(stopping);
        assertEquals(BackgroundStartRuntime.State.STOPPED, BackgroundStartRuntime.currentState());
    }

    @Test
    public void installingAdaptersDoesNotEnablePolicyEnforcement() {
        long epoch = BackgroundStartRuntime.beginInstallation();
        try {
            assertEquals(false, BackgroundStartRuntime.isReady(epoch));
            assertEquals(BackgroundStartRuntime.State.INSTALLING, BackgroundStartRuntime.currentState());
        } finally {
            BackgroundStartRuntime.markStopped(BackgroundStartRuntime.beginStopping());
        }
    }

    @Test
    public void stoppedRuntimeCannotBeActivatedByLateReadiness() {
        long epoch = BackgroundStartRuntime.beginInstallation();
        BackgroundStartRuntime.markStopped(BackgroundStartRuntime.beginStopping());
        assertEquals(false, BackgroundStartRuntime.markReady(epoch));
        assertEquals(false, BackgroundStartRuntime.markReady(BackgroundStartRuntime.currentEpoch()));
        assertEquals(BackgroundStartRuntime.State.STOPPED, BackgroundStartRuntime.currentState());
    }

    @Test
    public void lostSourceSuspendsEnforcementWithoutReplacingAdapterEpoch() {
        long epoch = BackgroundStartRuntime.beginInstallation();
        try {
            assertEquals(true, BackgroundStartRuntime.markReady(epoch));
            assertEquals(true, BackgroundStartRuntime.suspend(epoch));
            assertEquals(false, BackgroundStartRuntime.isReady(epoch));
            assertEquals(epoch, BackgroundStartRuntime.currentEpoch());
            assertEquals(true, BackgroundStartRuntime.markReady(epoch));
        } finally {
            BackgroundStartRuntime.markStopped(BackgroundStartRuntime.beginStopping());
        }
    }

    @Test
    public void oldSourceCannotSuspendNewRuntimeOrReviveStoppedRuntime() {
        long old = BackgroundStartRuntime.beginInstallation();
        long current = BackgroundStartRuntime.beginInstallation();
        assertEquals(true, BackgroundStartRuntime.markReady(current));
        assertEquals(false, BackgroundStartRuntime.suspend(old));
        assertEquals(true, BackgroundStartRuntime.isReady(current));
        long stopping = BackgroundStartRuntime.beginStopping();
        assertEquals(false, BackgroundStartRuntime.suspend(stopping));
        BackgroundStartRuntime.markStopped(stopping);
        assertEquals(false, BackgroundStartRuntime.suspend(stopping));
    }
}
