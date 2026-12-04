package nep.timeline.cirno.services;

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
}
