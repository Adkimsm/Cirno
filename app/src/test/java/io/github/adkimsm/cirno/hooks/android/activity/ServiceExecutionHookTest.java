package io.github.adkimsm.cirno.hooks.android.activity;

import io.github.libxposed.api.XposedInterface;
import org.junit.Test;

import java.lang.reflect.Proxy;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.*;

public class ServiceExecutionHookTest {
    @FunctionalInterface interface Original { Object run() throws Throwable; }

    private XposedInterface.Chain chain(Original original) {
        return (XposedInterface.Chain) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{XposedInterface.Chain.class}, (proxy, method, args) -> {
                    assertEquals("proceed", method.getName());
                    return original.run();
                });
    }

    @Test public void observationPreservesBooleanResultAndCallsOriginalOnce() throws Throwable {
        var calls = new AtomicInteger();
        assertEquals(false, ServiceExecutionHook.observe(chain(() -> {
            assertEquals(1, calls.incrementAndGet());
            return false;
        }), () -> () -> {
            assertEquals(2, calls.incrementAndGet());
            throw new IllegalStateException("module error");
        }));
        assertEquals(2, calls.get());
    }

    @Test public void failedBeforeObservationDoesNotSuppressOriginal() throws Throwable {
        assertEquals(true, ServiceExecutionHook.observe(chain(() -> true), () -> {
            throw new IllegalStateException("capture error");
        }));
    }

    @Test public void throwingDispatchPropagatesUntouchedAndStillObservesCleanup() {
        var original = new IllegalStateException("dispatch");
        var after = new AtomicInteger();
        assertSame(original, assertThrows(IllegalStateException.class, () -> ServiceExecutionHook.observe(
                chain(() -> { throw original; }), () -> after::incrementAndGet)));
        assertEquals(1, after.get());
    }

    @Test public void throwingBumpDoesNotPublishRecovery() {
        var original = new IllegalStateException("bump");
        var after = new AtomicInteger();
        assertSame(original, assertThrows(IllegalStateException.class, () -> ServiceExecutionHook.observe(
                chain(() -> { throw original; }), () -> after::incrementAndGet, true)));
        assertEquals(0, after.get());
    }

    @Test public void callerScopeIsNestedAndRestoredOnException() throws Throwable {
        ThreadLocal<ServiceExecutionHook.Caller> slot = new ThreadLocal<>();
        var outer = new ServiceExecutionHook.Caller(new Object(), 10042, 12);
        var inner = new ServiceExecutionHook.Caller(new Object(), 10043, 13);
        assertEquals(true, ServiceExecutionHook.withCaller(slot, outer, () -> {
            assertSame(outer, slot.get());
            assertThrows(IllegalStateException.class, () -> ServiceExecutionHook.withCaller(slot, inner,
                    () -> { assertSame(inner, slot.get()); throw new IllegalStateException(); }));
            assertSame(outer, slot.get());
            return true;
        }));
        assertNull(slot.get());
    }

    @Test public void nestedInternalCleanupCannotReuseClientIdentity() throws Throwable {
        ThreadLocal<ServiceExecutionHook.Caller> slot = new ThreadLocal<>();
        var client = new ServiceExecutionHook.Caller(new Object(), 10042, 12);
        ServiceExecutionHook.withCaller(slot, client, () -> {
            ServiceExecutionHook.withCaller(slot, null, () -> { assertNull(slot.get()); return null; });
            assertSame(client, slot.get());
            return null;
        });
        assertNull(slot.get());
    }
}
