package nep.timeline.cirno.hooks.android.activity;

import android.app.ActivityOptions;
import android.content.Intent;

import java.lang.reflect.Proxy;
import java.util.concurrent.atomic.AtomicInteger;

import io.github.libxposed.api.XposedInterface.Chain;
import nep.timeline.cirno.services.BackgroundStartRuntime;
import org.junit.Test;

import static org.junit.Assert.*;

public class ComponentGateHookTest {
    @FunctionalInterface private interface Original { Object run() throws Throwable; }

    private static Chain chain(Original original) {
        return (Chain) Proxy.newProxyInstance(ComponentGateHookTest.class.getClassLoader(),
                new Class<?>[]{Chain.class}, (proxy, method, args) -> {
                    assertEquals("proceed", method.getName());
                    return original.run();
                });
    }

    @Test public void retrievesNullOnlyForItsOwnRefusal() throws Throwable {
        var calls = new AtomicInteger();
        Object scope = new Object();
        var chain = chain(() -> {
            calls.incrementAndGet();
            throw new ComponentGateHook.Refusal(scope);
        });
        assertNull(ComponentGateHook.withRefusal(chain, scope, () -> null));
        assertEquals(1, calls.get());
    }

    @Test public void foreignNestedRefusalReachesOwningScopeAndCleansUpOnce() throws Throwable {
        Object owner = new Object();
        Object nested = new Object();
        var cleanup = new AtomicInteger();
        var refusal = new ComponentGateHook.Refusal(owner);
        Chain inner = chain(() -> { throw refusal; });
        Chain outer = chain(() -> ComponentGateHook.withRefusal(inner, nested, () -> {
            fail("nested request cannot consume outer refusal");
            return null;
        }));
        assertEquals(77, ComponentGateHook.withRefusal(outer, owner, () -> {
            cleanup.incrementAndGet();
            return 77;
        }));
        assertEquals(1, cleanup.get());
    }

    @Test public void preservesPlatformReturnAndExceptionWithoutRetrying() throws Throwable {
        var calls = new AtomicInteger();
        var error = new SecurityException("platform");
        var sentinel = new Object();
        assertSame(sentinel, ComponentGateHook.withRefusal(chain(() -> {
            calls.incrementAndGet();
            return sentinel;
        }), new Object(), AssertNever::refused));
        assertSame(error, assertThrows(SecurityException.class, () -> ComponentGateHook.withRefusal(chain(() -> {
            calls.incrementAndGet();
            throw error;
        }), new Object(), AssertNever::refused)));
        assertEquals(2, calls.get());
    }

    @Test public void activitySignaturesDistinguishTwelveAndTransitionVersions() {
        assertEquals(ActivityOptions.class, ActivityStartGateHook.innerArgs(31)[6]);
        assertEquals(10, ActivityStartGateHook.innerArgs(31).length);
        assertEquals("com.android.server.wm.TaskFragment", ActivityStartGateHook.innerArgs(32)[8]);
        assertEquals(boolean.class, ActivityStartGateHook.initialArgs(33)[4]);
        assertEquals(int.class, ActivityStartGateHook.innerArgs(34)[8]);
        assertEquals("com.android.server.wm.BackgroundActivityStartController$BalVerdict",
                ActivityStartGateHook.innerArgs(35)[8]);
        assertArrayEquals(ActivityStartGateHook.innerArgs(35), ActivityStartGateHook.innerArgs(36));
    }

    @Test public void serviceSignaturesDistinguishSandboxLongFlagsAndFinalOverload() {
        assertEquals(int.class, ServiceStartGateHook.bindArgs(32)[5]);
        assertEquals(boolean.class, ServiceStartGateHook.bindArgs(33)[7]);
        assertEquals(long.class, ServiceStartGateHook.bindArgs(34)[5]);
        assertEquals(Intent.class, ServiceStartGateHook.retrieveArgs(32)[0]);
        assertEquals(11, ServiceStartGateHook.retrieveArgs(32).length);
        assertEquals(14, ServiceStartGateHook.retrieveArgs(33).length);
        assertEquals(16, ServiceStartGateHook.retrieveArgs(34).length);
        assertEquals(18, ServiceStartGateHook.retrieveArgs(36).length);
    }

    @Test public void newEpochIsNotReadyAndCannotReusePreviousReadiness() {
        long previous = BackgroundStartRuntime.beginInstallation();
        assertTrue(BackgroundStartRuntime.markReady(previous));
        long now = BackgroundStartRuntime.beginInstallation();
        try {
            assertFalse(BackgroundStartRuntime.isReady(previous));
            assertFalse(BackgroundStartRuntime.isReady(now));
            assertFalse(BackgroundStartRuntime.markReady(previous));
        } finally {
            BackgroundStartRuntime.markStopped(BackgroundStartRuntime.beginStopping());
        }
    }

    @Test public void profileForwardingUsesOnlyFixedFrameworkAliases() {
        assertTrue(ActivityStartGateHook.isProfileForwarder("com.android.internal.app.ForwardIntentToParent"));
        assertTrue(ActivityStartGateHook.isProfileForwarder("com.android.internal.app.ForwardIntentToManagedProfile"));
        assertFalse(ActivityStartGateHook.isProfileForwarder("com.android.internal.app.IntentForwarderActivity"));
        assertFalse(ActivityStartGateHook.isProfileForwarder("fake.ForwardIntentToManagedProfile"));
        assertFalse(ActivityStartGateHook.isProfileForwarder("com.android.internal.app.ChooserActivity"));
        assertFalse(ActivityStartGateHook.isProfileForwarder(null));
    }

    @Test public void resolverAsUserTransportPreservesSourceAndOptionsArgumentPositions() {
        var user = ShareActivityDispatchHook.userSenderArgs();
        assertEquals(12, user.length);
        assertSame(Intent.class, user[3]);
        assertSame(String.class, user[4]);
        assertSame(android.os.Bundle.class, user[10]);
        assertSame(int.class, user[11]);
    }

    private static final class AssertNever {
        static Object refused() { fail("not a module refusal"); return null; }
    }
}
