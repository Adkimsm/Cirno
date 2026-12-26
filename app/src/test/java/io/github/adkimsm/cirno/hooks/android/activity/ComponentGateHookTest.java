package io.github.adkimsm.cirno.hooks.android.activity;

import android.app.ActivityOptions;
import android.content.Intent;
import android.os.IBinder;

import java.lang.reflect.Proxy;
import java.util.concurrent.atomic.AtomicInteger;

import io.github.libxposed.api.XposedInterface.Chain;
import io.github.adkimsm.cirno.services.BackgroundStartRuntime;
import io.github.adkimsm.cirno.framework.HookTarget;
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

    static class PermissionContract {
        boolean check(int value) { return true; }
        boolean check(int value, String data) { return true; }
        int wrongReturn(int value) { return 0; }
    }

    @Test public void exactFallbackSelectsFirstSupportedCandidateAndSkipsMissingVendorClasses() {
        var hook = new ComponentGateHook(getClass().getClassLoader()) {
            @Override protected HookTarget[] getTargets() { return new HookTarget[0]; }
        };
        String owner = PermissionContract.class.getName();
        Object[] missingVendor = {int.class, "missing.vendor.OpCheckData"};
        Object[] shorter = {int.class};
        Object[] longer = {int.class, String.class};
        assertArrayEquals(new Class<?>[]{int.class}, hook.methodWithFallback(owner, "check", boolean.class,
                shorter, longer, missingVendor).getParameterTypes());
        assertArrayEquals(new Class<?>[]{int.class, String.class}, hook.methodWithFallback(owner, "check", boolean.class,
                missingVendor, new Object[]{long.class}, longer).getParameterTypes());
        assertArrayEquals(new Class<?>[]{int.class}, hook.methodWithFallback(owner, "check", boolean.class,
                missingVendor, shorter, longer).getParameterTypes());
        assertThrows(NoSuchMethodError.class, () -> hook.methodWithFallback(owner, "check", boolean.class,
                new Object[]{long.class}, missingVendor));
        assertThrows(IllegalStateException.class, () -> hook.methodWithFallback(owner, "wrongReturn", boolean.class,
                shorter, longer));
    }

    @Test public void android14RetrieveDistinguishesVendorProcessFromExtraBoolean() {
        var candidates = ServiceStartGateHook.retrieveCandidates(34);
        assertArrayEquals(ServiceStartGateHook.retrieveArgs(34), candidates[0]);
        assertFalse(ServiceStartGateHook.hasExtraRetrieveFlag(candidates[0]));
        assertEquals(18, candidates[1].length);
        assertEquals("com.android.server.am.ProcessRecord", candidates[1][16]);
        assertFalse(ServiceStartGateHook.hasExtraRetrieveFlag(candidates[1]));
        assertArrayEquals(ServiceStartGateHook.retrieveArgs(35), candidates[2]);
        assertTrue(ServiceStartGateHook.hasExtraRetrieveFlag(candidates[2]));
        assertTrue(ServiceStartGateHook.hasExtraRetrieveFlag(ServiceStartGateHook.retrieveCandidates(35)[1]));
    }

    @Test public void android14CanceledResultDistinguishesSevenArgumentOverloads() {
        var candidates = ActivityStartGateHook.resultCandidates(34);
        Object[][] expected = {
                {-1, "caller", 42, 0, null, null}, {-1, "caller", 42, 0, null, null, false},
                {-1, "caller", 42, 0, null, null, null}, {-1, "caller", 42, 0, null, null, null, false}
        };
        assertEquals(expected.length, candidates.length);
        for (int i = 0; i < candidates.length; i++) {
            Class<?>[] types = java.util.Arrays.stream(candidates[i])
                    .map(type -> type instanceof String ? Object.class : (Class<?>) type).toArray(Class<?>[]::new);
            assertArrayEquals(expected[i], ActivityStartGateHook.canceledResultArgs(types, "caller", 42));
        }
    }

    @Test public void android17ActivityStarterAndSendResultSupportCallerInfoOverloads() {
        var inner = ActivityStartGateHook.innerCandidates(37);
        assertEquals(2, inner.length);
        assertEquals(12, inner[0].length);
        assertEquals("com.android.server.wm.ActivityCallerState$CallerInfo", inner[0][11]);
        assertEquals(11, inner[1].length);

        var unchecked = ActivityStartGateHook.uncheckedCandidates(37);
        assertEquals(3, unchecked.length);
        assertEquals(16, unchecked[0].length);
        assertEquals("com.android.server.wm.TaskDisplayArea", unchecked[0][6]);
        assertEquals("com.android.server.wm.ActivityCallerState$CallerInfo", unchecked[0][15]);
        assertEquals(14, unchecked[1].length);
        assertEquals(13, unchecked[2].length);

        var results = ActivityStartGateHook.resultCandidates(37);
        Object[][] expected = {
                {-1, "caller", 42, 0, null, null, null, null},
                {-1, "caller", 42, 0, null, null, null, false, null},
                {-1, "caller", 42, 0, null, null, null},
                {-1, "caller", 42, 0, null, null, null, false}
        };
        assertEquals(expected.length, results.length);
        for (int i = 0; i < results.length; i++) {
            Class<?>[] types = java.util.Arrays.stream(results[i])
                    .map(type -> type instanceof String ? Object.class : (Class<?>) type).toArray(Class<?>[]::new);
            assertArrayEquals(expected[i], ActivityStartGateHook.canceledResultArgs(types, "caller", 42));
        }
    }

    static class FlymeInterceptorContract {
        boolean intercept(Intent intent, android.content.pm.ResolveInfo resolveInfo,
                android.content.pm.ActivityInfo activityInfo, String resolvedType, Object task,
                Object fragment, int pid, int uid, ActivityOptions options, Object area) { return false; }

        boolean intercept(Intent intent, android.content.pm.ResolveInfo resolveInfo,
                android.content.pm.ActivityInfo activityInfo, String resolvedType, Object task,
                Object fragment, int pid, int uid, ActivityOptions options, Object area,
                boolean componentSpecified, boolean appSwitch, IBinder resultTo, int requestCode,
                Object resultRecord) { return false; }
    }

    static class Flyme14ArgInterceptorContract {
        boolean intercept(Intent intent, android.content.pm.ResolveInfo resolveInfo,
                android.content.pm.ActivityInfo activityInfo, String resolvedType, Object task,
                Object fragment, int pid, int uid, ActivityOptions options, Object area) { return false; }

        boolean intercept(Intent intent, android.content.pm.ResolveInfo resolveInfo,
                android.content.pm.ActivityInfo activityInfo, String resolvedType, Object task,
                Object fragment, int pid, int uid, ActivityOptions options, Object area,
                boolean flag, IBinder resultTo, int requestCode, Object resultRecord) { return false; }
    }

    static class StandardInterceptorContract {
        boolean intercept(Intent intent, android.content.pm.ResolveInfo resolveInfo,
                android.content.pm.ActivityInfo activityInfo, String resolvedType, Object task,
                Object fragment, int pid, int uid, ActivityOptions options, Object area,
                boolean componentSpecified) { return false; }
    }

    static class Flyme11ArgInterceptorContract {
        boolean intercept(Intent intent, android.content.pm.ResolveInfo resolveInfo,
                android.content.pm.ActivityInfo activityInfo, String resolvedType, Object task,
                int pid, int uid, ActivityOptions options) { return false; }

        boolean intercept(Intent intent, android.content.pm.ResolveInfo resolveInfo,
                android.content.pm.ActivityInfo activityInfo, String resolvedType, Object task,
                int pid, int uid, ActivityOptions options, boolean appSwitch, IBinder resultTo,
                int requestCode) { return false; }
    }

    static class LegacyInterceptorContract {
        boolean intercept(Intent intent, android.content.pm.ResolveInfo resolveInfo,
                android.content.pm.ActivityInfo activityInfo, String resolvedType, Object task,
                int pid, int uid, ActivityOptions options) { return false; }
    }

    @Test public void activityInterceptorFallbackSelectsActualFlymeEntryInsteadOfUnusedWrapper() {
        var hook = new ComponentGateHook(getClass().getClassLoader()) {
            @Override protected HookTarget[] getTargets() { return new HookTarget[0]; }
        };
        for (int sdk = 35; sdk <= 38; sdk++) {
            // System-server-only types use placeholders in the local reflection contracts.
            var candidates = java.util.Arrays.stream(ActivityStartGateHook.redirectCandidates(sdk))
                    .map(args -> java.util.Arrays.stream(args)
                            .map(arg -> arg instanceof String ? Object.class : arg).toArray())
                    .toArray(Object[][]::new);
            var flyme = hook.methodWithFallback(FlymeInterceptorContract.class.getName(), "intercept",
                    boolean.class, candidates);
            assertEquals(15, flyme.getParameterCount());
            assertSame(IBinder.class, flyme.getParameterTypes()[12]);
            if (sdk == 35) {
                var flyme14 = hook.methodWithFallback(Flyme14ArgInterceptorContract.class.getName(),
                        "intercept", boolean.class, candidates);
                assertEquals(14, flyme14.getParameterCount());
                assertSame(IBinder.class, flyme14.getParameterTypes()[11]);
                assertEquals("com.android.server.wm.ActivityRecord", ActivityStartGateHook.redirectCandidates(sdk)[1][13]);
            }
            assertEquals(11, hook.methodWithFallback(StandardInterceptorContract.class.getName(),
                    "intercept", boolean.class, candidates).getParameterCount());
        }
    }

    @Test public void activityInterceptorFallbackSupportsLegacyFlymeElevenArgEntry() {
        var hook = new ComponentGateHook(getClass().getClassLoader()) {
            @Override protected HookTarget[] getTargets() { return new HookTarget[0]; }
        };
        for (int sdk = 31; sdk <= 33; sdk++) {
            var candidates = java.util.Arrays.stream(ActivityStartGateHook.redirectCandidates(sdk))
                    .map(args -> java.util.Arrays.stream(args)
                            .map(arg -> arg instanceof String ? Object.class : arg).toArray())
                    .toArray(Object[][]::new);
            var flyme11 = hook.methodWithFallback(Flyme11ArgInterceptorContract.class.getName(),
                    "intercept", boolean.class, candidates);
            assertEquals(11, flyme11.getParameterCount());
            assertSame(boolean.class, flyme11.getParameterTypes()[8]);
            assertSame(IBinder.class, flyme11.getParameterTypes()[9]);
            assertSame(int.class, flyme11.getParameterTypes()[10]);
            assertEquals(8, hook.methodWithFallback(LegacyInterceptorContract.class.getName(),
                    "intercept", boolean.class, candidates).getParameterCount());
        }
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

    private static final class AssertNever {
        static Object refused() { fail("not a module refusal"); return null; }
    }
}
