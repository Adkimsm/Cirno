package nep.timeline.cirno.hooks.android.activity;

import android.app.ActivityOptions;
import android.content.Intent;
import android.os.IBinder;

import java.lang.reflect.Proxy;
import java.util.concurrent.atomic.AtomicInteger;

import io.github.libxposed.api.XposedInterface.Chain;
import nep.timeline.cirno.services.BackgroundStartRuntime;
import nep.timeline.cirno.framework.HookTarget;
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

    @Test public void activityPermissionCandidatesPreserveCallerIndexesAndAppendOnlyKnownRomData() {
        var candidates = ActivityStartGateHook.permissionArgs();
        assertEquals(3, candidates.length);
        assertEquals(13, candidates[0].length);
        assertEquals(12, candidates[1].length);
        assertEquals(14, candidates[2].length);
        for (var args : candidates) {
            assertSame(Intent.class, args[0]);
            assertSame(android.content.pm.ActivityInfo.class, args[1]);
            assertSame(int.class, args[4]);
            assertSame(int.class, args[5]);
            assertEquals("com.android.server.wm.WindowProcessController", args[10]);
            assertEquals("com.android.server.wm.ActivityRecord", args[11]);
            assertArrayEquals(candidates[1], java.util.Arrays.copyOf(args, 12));
        }
        assertEquals("com.android.server.wm.Task", candidates[0][12]);
        assertArrayEquals(candidates[0], java.util.Arrays.copyOf(candidates[2], 13));
        assertEquals("com.android.server.wm.ActivityTaskSupervisorStub$OpCheckData", candidates[2][13]);
    }

    static class PermissionContract {
        boolean check(int value) { return true; }
        boolean check(int value, String data) { return true; }
        int wrongReturn(int value) { return 0; }
    }

    @Test public void exactFallbackSelectsFirstSupportedCandidateAndSkipsMissingVendorClasses() {
        var hook = new ComponentGateHook(getClass().getClassLoader(), "测试组件门禁") {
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

    @Test public void android16PrefersIntegerInitialStateAndAcceptsBackportedVerdict() {
        var candidates = ActivityStartGateHook.initialCandidates(36);
        assertEquals(2, candidates.length);
        assertArrayEquals(ActivityStartGateHook.initialArgs(36), candidates[0]);
        assertArrayEquals(ActivityStartGateHook.initialArgs(37), candidates[1]);
        assertEquals(1, ActivityStartGateHook.initialCandidates(35).length);
        assertEquals(1, ActivityStartGateHook.initialCandidates(37).length);
    }

    @Test public void androidSeventeenActivitySignaturesIncludeAllowlistAndBalVerdict() {
        assertArrayEquals(ActivityStartGateHook.innerArgs(35), ActivityStartGateHook.uncheckedArgs(35));
        var sixteen = ActivityStartGateHook.uncheckedArgs(36);
        assertEquals(13, sixteen.length);
        assertEquals("com.android.server.wm.Transition", sixteen[11]);
        assertSame(boolean.class, sixteen[12]);
        var seventeen = ActivityStartGateHook.uncheckedArgs(37);
        assertEquals(14, seventeen.length);
        assertArrayEquals(sixteen, java.util.Arrays.copyOf(seventeen, sixteen.length));
        assertSame(int.class, seventeen[13]);
        assertSame(int.class, ActivityStartGateHook.initialArgs(36)[8]);
        var initial = ActivityStartGateHook.initialArgs(37);
        assertEquals(10, initial.length);
        assertEquals("com.android.server.wm.BackgroundActivityStartController$BalVerdict", initial[8]);
        assertSame(int.class, initial[9]);
        assertArrayEquals(seventeen, ActivityStartGateHook.uncheckedArgs(38));
        assertArrayEquals(initial, ActivityStartGateHook.initialArgs(38));
    }

    @Test public void activityInterceptorSignaturesPreserveLegacyArgumentsAndAddComponentSpecified() {
        Object[] legacy = {Intent.class, android.content.pm.ResolveInfo.class,
                android.content.pm.ActivityInfo.class, String.class, "com.android.server.wm.Task",
                int.class, int.class, ActivityOptions.class};
        for (int sdk = 31; sdk <= 33; sdk++)
            assertArrayEquals(legacy, ActivityStartGateHook.redirectArgs(sdk));
        Object[] fourteen = {Intent.class, android.content.pm.ResolveInfo.class,
                android.content.pm.ActivityInfo.class, String.class, "com.android.server.wm.Task",
                "com.android.server.wm.TaskFragment", int.class, int.class, ActivityOptions.class};
        assertArrayEquals(fourteen, ActivityStartGateHook.redirectArgs(34));
        var fifteen = ActivityStartGateHook.redirectArgs(35);
        assertEquals(10, fifteen.length);
        assertArrayEquals(fourteen, java.util.Arrays.copyOf(fifteen, fourteen.length));
        assertEquals("com.android.server.wm.TaskDisplayArea", fifteen[9]);
        var sixteen = ActivityStartGateHook.redirectArgs(36);
        assertEquals(11, sixteen.length);
        assertArrayEquals(fifteen, java.util.Arrays.copyOf(sixteen, fifteen.length));
        assertSame(boolean.class, sixteen[10]);
        var seventeen = ActivityStartGateHook.redirectArgs(37);
        assertEquals(12, seventeen.length);
        assertArrayEquals(sixteen, java.util.Arrays.copyOf(seventeen, sixteen.length));
        assertSame(boolean.class, seventeen[11]);
        assertArrayEquals(seventeen, ActivityStartGateHook.redirectArgs(38));
    }

    @Test public void activityInterceptorCandidatesPreferFlymeEntryAndPreserveStandardFallbacks() {
        for (int sdk = 31; sdk <= 38; sdk++) {
            var candidates = ActivityStartGateHook.redirectCandidates(sdk);
            int standard = sdk == 35 ? 2 : 1;
            assertEquals(standard + (sdk == 34 || sdk == 35 || sdk >= 37 ? 2 : 1), candidates.length);
            var flyme = candidates[0];
            assertEquals(15, flyme.length);
            assertArrayEquals(ActivityStartGateHook.redirectArgs(37), java.util.Arrays.copyOf(flyme, 12));
            assertSame(Intent.class, flyme[0]);
            assertSame(android.content.pm.ActivityInfo.class, flyme[2]);
            assertSame(IBinder.class, flyme[12]);
            assertSame(int.class, flyme[13]);
            assertEquals("com.android.server.wm.ActivityRecord", flyme[14]);
            assertArrayEquals(ActivityStartGateHook.redirectArgs(sdk), candidates[standard]);
            if (candidates.length > standard + 1)
                assertArrayEquals(ActivityStartGateHook.redirectArgs(sdk == 34 ? 35 : 36), candidates[standard + 1]);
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

    @Test public void activityInterceptorFallbackSelectsActualFlymeEntryInsteadOfUnusedWrapper() {
        var hook = new ComponentGateHook(getClass().getClassLoader(), "测试组件门禁") {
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

    @Test public void androidSeventeenServiceAssociationUsesTypeAndExtrasOverload() {
        Object[] legacy = {String.class, int.class, String.class, int.class};
        assertArrayEquals(legacy, ServiceStartGateHook.associationArgs(31));
        assertArrayEquals(legacy, ServiceStartGateHook.associationArgs(36));
        Object[] current = {String.class, int.class, String.class, int.class,
                int.class, android.os.Bundle.class};
        assertArrayEquals(current, ServiceStartGateHook.associationArgs(37));
        assertArrayEquals(current, ServiceStartGateHook.associationArgs(38));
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
