package io.github.adkimsm.cirno.hooks.android.xiaomi;

import android.os.Process;

import java.lang.reflect.Executable;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import io.github.adkimsm.cirno.framework.HookTarget;
import io.github.adkimsm.cirno.hooks.android.binder.MilletBinderTransHook;
import io.github.adkimsm.cirno.reflect.CakeHooker;
import io.github.libxposed.api.XposedInterface;
import org.junit.Test;

import static org.junit.Assert.*;

public class XiaomiFreezeDenyHookTest {
    static class LegacyGreezeStub {
        public void reportLoopOnce() {}
        public List<Integer> freezeUids(int[] u, long t, int f, String r, boolean c) { return null; }
        public List<Integer> freezePids(int[] p, long t, int f, String r) { return null; }
        public boolean freezeAction(int u, int f, String r, boolean c) { return true; }
        public void reportBinderTrans(int a, int b, int c, int d, int e, boolean ow, long ts, int fb) {}
        public void reportSignal(int uid, int pid, long now) {}
    }

    static class HyperOsGreezeStub {
        public void reportLoopOnce() {}
        public List<Integer> freezeUids(int[] u, long t, int f, String r, boolean c) { return null; }
        public List<Integer> freezePids(int[] p, long t, int f, String r) { return null; }
        public boolean freezeAction(int u, int f, String r, boolean c) { return true; }
        public void freezeFloatWins(List<Integer> uids, String reason) {}
        public void reportBinderTrans(int a, int b, int c, int d, int e, boolean ow, long ts, int fb, int code) {}
        public void reportSignal(int uid, int pid, long now, int sig) {}
    }

    static class PowerFrozenStub {
        public static boolean isEnable() { return true; }
    }

    @Test
    public void nonXiaomiReturnsNoTargets() {
        ClassLoader cl = getClass().getClassLoader();
        XiaomiFreezeDenyHook hook = new XiaomiFreezeDenyHook(cl);
        assertEquals(0, hook.getTargets().length);
        assertTrue(hook.isIgnoreError());
    }

    @Test
    public void legacyMiuiResolvesFiveTargetsAndReturnsSafeDefaults() throws Throwable {
        ClassLoader cl = getClass().getClassLoader();
        String greeze = LegacyGreezeStub.class.getName();
        String pfm = PowerFrozenStub.class.getName();

        Map<String, ResolvedTarget> resolved = resolveAll(
                XiaomiFreezeDenyHook.targetsFor(greeze, pfm), cl);
        assertEquals(5, resolved.size());
        assertTrue(resolved.containsKey(greeze + "#reportLoopOnce"));
        assertTrue(resolved.containsKey(greeze + "#freezeUids"));
        assertTrue(resolved.containsKey(greeze + "#freezePids"));
        assertTrue(resolved.containsKey(greeze + "#freezeAction"));
        assertTrue(resolved.containsKey(pfm + "#isEnable"));
        assertFalse(resolved.containsKey(greeze + "#freezeFloatWins"));

        verifyCallbacks(resolved, greeze, pfm);
    }

    @Test
    public void hyperOsResolvesAllSixTargetsAndReturnsFreshLists() throws Throwable {
        ClassLoader cl = getClass().getClassLoader();
        String greeze = HyperOsGreezeStub.class.getName();
        String pfm = PowerFrozenStub.class.getName();

        Map<String, ResolvedTarget> resolved = resolveAll(
                XiaomiFreezeDenyHook.targetsFor(greeze, pfm), cl);
        assertEquals(6, resolved.size());
        assertTrue(resolved.containsKey(greeze + "#freezeFloatWins"));

        verifyCallbacks(resolved, greeze, pfm);

        ResolvedTarget freezeUids = resolved.get(greeze + "#freezeUids");
        Object first = invokeBefore(freezeUids);
        Object second = invokeBefore(freezeUids);
        assertTrue(first instanceof List<?>);
        assertTrue(((List<?>) first).isEmpty());
        assertNotSame(first, second);
    }

    @Test
    public void milletBinderTransHookResolvesBothEightAndNineParams() throws Throwable {
        ClassLoader cl = getClass().getClassLoader();
        MilletBinderTransHook hook = new MilletBinderTransHook(cl);

        Method m8 = (Method) resolveSingle(hook.targetsFor(LegacyGreezeStub.class.getName()), cl);
        Method m9 = (Method) resolveSingle(hook.targetsFor(HyperOsGreezeStub.class.getName()), cl);
        assertEquals(8, m8.getParameterCount());
        assertEquals(9, m9.getParameterCount());
    }

    @Test
    public void reportSignalHookResolvesThreeAndFourParamsAndFiltersNonKillSignals() throws Throwable {
        ClassLoader cl = getClass().getClassLoader();
        ReportSignalHook hook = new ReportSignalHook(cl);

        Method m3 = (Method) resolveSingle(hook.targetsFor(LegacyGreezeStub.class.getName()), cl);
        Method m4 = (Method) resolveSingle(hook.targetsFor(HyperOsGreezeStub.class.getName()), cl);
        assertEquals(3, m3.getParameterCount());
        assertEquals(4, m4.getParameterCount());

        assertTrue(ReportSignalHook.isKillSignal(new Object[]{10100, 1234, 999L}));
        assertTrue(ReportSignalHook.isKillSignal(new Object[]{10100, 1234, 999L, Process.SIGNAL_KILL}));
        assertFalse(ReportSignalHook.isKillSignal(new Object[]{10100, 1234, 999L, 3}));
        assertFalse(ReportSignalHook.isKillSignal(new Object[]{10100, 1234, 999L, 6}));
        assertFalse(ReportSignalHook.isKillSignal(new Object[]{10100, 1234, 999L, 15}));
    }

    private static void verifyCallbacks(Map<String, ResolvedTarget> resolved, String greeze, String pfm) {
        assertNull(invokeBefore(resolved.get(greeze + "#reportLoopOnce")));
        assertEquals(List.of(), invokeBefore(resolved.get(greeze + "#freezeUids")));
        assertEquals(List.of(), invokeBefore(resolved.get(greeze + "#freezePids")));
        assertEquals(Boolean.FALSE, invokeBefore(resolved.get(greeze + "#freezeAction")));
        assertEquals(Boolean.FALSE, invokeBefore(resolved.get(pfm + "#isEnable")));
        if (resolved.containsKey(greeze + "#freezeFloatWins")) {
            assertNull(invokeBefore(resolved.get(greeze + "#freezeFloatWins")));
        }
    }

    private static Object invokeBefore(ResolvedTarget target) {
        XposedInterface.Chain chain = (XposedInterface.Chain) Proxy.newProxyInstance(
                XiaomiFreezeDenyHookTest.class.getClassLoader(),
                new Class<?>[]{XposedInterface.Chain.class},
                (proxy, method, args) -> {
                    if ("getArgs".equals(method.getName())) return List.of();
                    if ("getExecutable".equals(method.getName())) return target.executable;
                    return null;
                });
        CakeHooker.BeforeHookCallback cb = new CakeHooker.BeforeHookCallback(chain);
        target.callback.call(cb);
        assertTrue("Expected target to returnAndSkip: " + target.label, cb.isSkipped());
        return cb.getSkipResult();
    }

    private static Executable resolveSingle(HookTarget[] targets, ClassLoader cl) throws Exception {
        assertEquals(1, targets.length);
        List<Executable> list = resolveExecutables(targets[0], cl);
        assertEquals(1, list.size());
        return list.get(0);
    }

    @SuppressWarnings("unchecked")
    private static List<Executable> resolveExecutables(HookTarget target, ClassLoader cl) throws Exception {
        Method resolve = HookTarget.class.getDeclaredMethod("resolve", ClassLoader.class);
        resolve.setAccessible(true);
        return (List<Executable>) resolve.invoke(target, cl);
    }

    private static Map<String, ResolvedTarget> resolveAll(HookTarget[] targets, ClassLoader cl) throws Exception {
        Method labelMethod = HookTarget.class.getDeclaredMethod("label");
        labelMethod.setAccessible(true);
        Method cbMethod = HookTarget.class.getDeclaredMethod("callbackFor", Executable.class);
        cbMethod.setAccessible(true);

        Map<String, ResolvedTarget> out = new HashMap<>();
        for (HookTarget target : targets) {
            List<Executable> execs = resolveExecutables(target, cl);
            if (execs.isEmpty()) continue;
            String label = (String) labelMethod.invoke(target);
            Executable exec = execs.get(0);
            CakeHooker.Callback cb = (CakeHooker.Callback) cbMethod.invoke(target, exec);
            out.put(label, new ResolvedTarget(label, exec, cb));
        }
        return out;
    }

    private record ResolvedTarget(String label, Executable executable, CakeHooker.Callback callback) {}
}
