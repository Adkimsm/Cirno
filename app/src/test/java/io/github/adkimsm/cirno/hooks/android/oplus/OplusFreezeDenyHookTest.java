package io.github.adkimsm.cirno.hooks.android.oplus;

import java.lang.reflect.Executable;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import io.github.adkimsm.cirno.framework.HookTarget;
import io.github.adkimsm.cirno.reflect.CakeHooker;
import io.github.libxposed.api.XposedInterface;
import org.junit.Test;

import static org.junit.Assert.*;

public class OplusFreezeDenyHookTest {
    static class HansManagerStub {
        public boolean isReady() { return true; }
        public boolean hansEnabled() { return true; }
    }

    static class HansDbConfigStub {
        public boolean isFastFreezerEnable() { return true; }
    }

    static class LegacyHansCGroup1ArgStub {
        public void forceUnfreezeAllAppsByCgroupV2(String reason) {}
    }

    static class MidHansCGroup2ArgStub {
        public void forceUnfreezeAllAppsByCgroupV2(String reason, boolean resetSm) {}
    }

    static class ModernHansCGroup3ArgStub {
        public void forceUnfreezeAllAppsByCgroupV2(String reason, boolean resetSm, boolean log) {}
    }

    static class FutureHansCGroupFallbackStub {
        public void forceUnfreezeAllAppsByCgroupV2(String reason, boolean resetSm, boolean log, int extra) {}
    }

    static class HansProcessFreezeStub {
        public void notifyMindfulGameSceneChange(boolean enter) {}
    }

    @Test
    public void nonOplusReturnsNoTargets() {
        ClassLoader cl = getClass().getClassLoader();
        OplusFreezeDenyHook hook = new OplusFreezeDenyHook(cl);
        assertEquals(0, hook.getTargets().length);
        assertTrue(hook.isIgnoreError());
    }

    @Test
    public void legacyColorOsResolvesFourTargetsAndReturnsSafeDefaults() throws Throwable {
        ClassLoader cl = getClass().getClassLoader();
        String manager = HansManagerStub.class.getName();
        String dbConfig = HansDbConfigStub.class.getName();
        String cgroup1 = LegacyHansCGroup1ArgStub.class.getName();
        String cgroup2 = MidHansCGroup2ArgStub.class.getName();
        String missingProcessFreeze = "com.android.server.am.NonExistentOplusHansProcessFreeze";

        Map<String, ResolvedTarget> resolved1 = resolveAll(
                OplusFreezeDenyHook.targetsFor(manager, dbConfig, cgroup1, missingProcessFreeze), cl);
        assertEquals(4, resolved1.size());
        assertEquals(1, resolved1.get(cgroup1 + "#forceUnfreezeAllAppsByCgroupV2").executable.getParameterCount());
        assertFalse(resolved1.containsKey(missingProcessFreeze + "#notifyMindfulGameSceneChange"));
        verifyCallbacks(resolved1, manager, dbConfig, cgroup1, missingProcessFreeze);

        Map<String, ResolvedTarget> resolved2 = resolveAll(
                OplusFreezeDenyHook.targetsFor(manager, dbConfig, cgroup2, missingProcessFreeze), cl);
        assertEquals(4, resolved2.size());
        assertEquals(2, resolved2.get(cgroup2 + "#forceUnfreezeAllAppsByCgroupV2").executable.getParameterCount());
        verifyCallbacks(resolved2, manager, dbConfig, cgroup2, missingProcessFreeze);
    }

    @Test
    public void modernColorOsResolvesAllFiveTargets() throws Throwable {
        ClassLoader cl = getClass().getClassLoader();
        String manager = HansManagerStub.class.getName();
        String dbConfig = HansDbConfigStub.class.getName();
        String cgroup = ModernHansCGroup3ArgStub.class.getName();
        String procFreeze = HansProcessFreezeStub.class.getName();

        Map<String, ResolvedTarget> resolved = resolveAll(
                OplusFreezeDenyHook.targetsFor(manager, dbConfig, cgroup, procFreeze), cl);
        assertEquals(5, resolved.size());
        assertEquals(3, resolved.get(cgroup + "#forceUnfreezeAllAppsByCgroupV2").executable.getParameterCount());
        assertTrue(resolved.containsKey(procFreeze + "#notifyMindfulGameSceneChange"));
        verifyCallbacks(resolved, manager, dbConfig, cgroup, procFreeze);
    }

    @Test
    public void futureForceUnfreezeOverloadMatchesFallbackFilter() throws Throwable {
        ClassLoader cl = getClass().getClassLoader();
        String manager = HansManagerStub.class.getName();
        String dbConfig = HansDbConfigStub.class.getName();
        String cgroup = FutureHansCGroupFallbackStub.class.getName();
        String procFreeze = HansProcessFreezeStub.class.getName();

        Map<String, ResolvedTarget> resolved = resolveAll(
                OplusFreezeDenyHook.targetsFor(manager, dbConfig, cgroup, procFreeze), cl);
        assertEquals(5, resolved.size());
        assertEquals(4, resolved.get(cgroup + "#forceUnfreezeAllAppsByCgroupV2").executable.getParameterCount());
        verifyCallbacks(resolved, manager, dbConfig, cgroup, procFreeze);
    }

    private static void verifyCallbacks(Map<String, ResolvedTarget> resolved,
                                        String manager, String dbConfig,
                                        String cgroup, String procFreeze) {
        assertEquals(Boolean.FALSE, invokeBefore(resolved.get(manager + "#isReady")));
        assertEquals(Boolean.FALSE, invokeBefore(resolved.get(manager + "#hansEnabled")));
        assertEquals(Boolean.FALSE, invokeBefore(resolved.get(dbConfig + "#isFastFreezerEnable")));
        assertNull(invokeBefore(resolved.get(cgroup + "#forceUnfreezeAllAppsByCgroupV2")));
        if (resolved.containsKey(procFreeze + "#notifyMindfulGameSceneChange")) {
            assertNull(invokeBefore(resolved.get(procFreeze + "#notifyMindfulGameSceneChange")));
        }
    }

    private static Object invokeBefore(ResolvedTarget target) {
        assertNotNull(target);
        XposedInterface.Chain chain = (XposedInterface.Chain) Proxy.newProxyInstance(
                OplusFreezeDenyHookTest.class.getClassLoader(),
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
