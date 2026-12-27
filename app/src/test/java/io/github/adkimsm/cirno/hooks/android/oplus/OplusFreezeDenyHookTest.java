package io.github.adkimsm.cirno.hooks.android.oplus;

import java.lang.reflect.Executable;
import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import io.github.adkimsm.cirno.framework.HookTarget;
import io.github.adkimsm.cirno.framework.HookTargetTestAccess;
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
    public void legacyColorOsResolvesThreeTargetsAndReturnsSafeDefaults() throws Throwable {
        ClassLoader cl = getClass().getClassLoader();
        String manager = HansManagerStub.class.getName();
        String dbConfig = HansDbConfigStub.class.getName();
        String missingProcessFreeze = "com.android.server.am.NonExistentOplusHansProcessFreeze";

        Map<String, ResolvedTarget> resolved = resolveAll(
                OplusFreezeDenyHook.targetsFor(manager, dbConfig, missingProcessFreeze), cl);
        assertEquals(3, resolved.size());
        assertFalse(resolved.containsKey(missingProcessFreeze + "#notifyMindfulGameSceneChange"));
        verifyCallbacks(resolved, manager, dbConfig, missingProcessFreeze);
    }

    @Test
    public void modernColorOsResolvesAllFourTargets() throws Throwable {
        ClassLoader cl = getClass().getClassLoader();
        String manager = HansManagerStub.class.getName();
        String dbConfig = HansDbConfigStub.class.getName();
        String procFreeze = HansProcessFreezeStub.class.getName();

        Map<String, ResolvedTarget> resolved = resolveAll(
                OplusFreezeDenyHook.targetsFor(manager, dbConfig, procFreeze), cl);
        assertEquals(4, resolved.size());
        assertTrue(resolved.containsKey(procFreeze + "#notifyMindfulGameSceneChange"));
        verifyCallbacks(resolved, manager, dbConfig, procFreeze);
    }

    private static void verifyCallbacks(Map<String, ResolvedTarget> resolved,
                                        String manager, String dbConfig,
                                        String procFreeze) {
        assertEquals(Boolean.FALSE, invokeBefore(resolved.get(manager + "#isReady")));
        assertEquals(Boolean.FALSE, invokeBefore(resolved.get(manager + "#hansEnabled")));
        assertEquals(Boolean.FALSE, invokeBefore(resolved.get(dbConfig + "#isFastFreezerEnable")));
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

    private static List<Executable> resolveExecutables(HookTarget target, ClassLoader cl) throws Exception {
        return HookTargetTestAccess.resolve(target, cl);
    }

    private static Map<String, ResolvedTarget> resolveAll(HookTarget[] targets, ClassLoader cl) throws Exception {
        Map<String, ResolvedTarget> out = new HashMap<>();
        for (HookTarget target : targets) {
            List<Executable> execs = resolveExecutables(target, cl);
            if (execs.isEmpty()) continue;
            String label = HookTargetTestAccess.label(target);
            Executable exec = execs.get(0);
            CakeHooker.Callback cb = HookTargetTestAccess.callbackFor(target, exec);
            out.put(label, new ResolvedTarget(label, exec, cb));
        }
        return out;
    }

    private record ResolvedTarget(String label, Executable executable, CakeHooker.Callback callback) {}
}
