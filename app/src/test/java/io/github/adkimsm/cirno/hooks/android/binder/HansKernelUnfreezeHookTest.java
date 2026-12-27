package io.github.adkimsm.cirno.hooks.android.binder;

import java.lang.reflect.Executable;
import java.lang.reflect.Proxy;
import java.util.Arrays;
import java.util.List;

import io.github.adkimsm.cirno.GlobalVars;
import io.github.adkimsm.cirno.configs.settings.GlobalSettings;
import io.github.adkimsm.cirno.framework.HookTarget;
import io.github.adkimsm.cirno.framework.HookTargetTestAccess;
import io.github.adkimsm.cirno.reflect.CakeHooker;
import io.github.libxposed.api.XposedInterface;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import static org.junit.Assert.*;

public class HansKernelUnfreezeHookTest {
    static class HansManagerStub {
        public void unfreezeForKernel(int type, int callerPid, int callerUid,
                                      int targetPid, int targetUid, String rpcName, int code) {}
    }

    private GlobalSettings previousSettings;

    @Before
    public void setUp() {
        previousSettings = GlobalVars.globalSettings;
        GlobalSettings settings = new GlobalSettings();
        settings.hookType = GlobalSettings.HOOK_TYPE_HANS;
        GlobalVars.globalSettings = settings;
    }

    @After
    public void tearDown() {
        GlobalVars.globalSettings = previousSettings;
    }

    @Test
    public void kernelConfigControlMessageMatchesExactTriple() {
        assertTrue(HansKernelUnfreezeHook.isKernelConfigControlMessage(-1, "PKG", -99));
        assertFalse(HansKernelUnfreezeHook.isKernelConfigControlMessage(-1, null, -99));
        assertFalse(HansKernelUnfreezeHook.isKernelConfigControlMessage(-1, "disablehans", -99));
        assertFalse(HansKernelUnfreezeHook.isKernelConfigControlMessage(-1, "PKG", 0));
        assertFalse(HansKernelUnfreezeHook.isKernelConfigControlMessage(10509, "PKG", -99));
    }

    @Test
    public void beforeCallbackAllowsKernelConfigControlMessageWithoutSkipping() throws Exception {
        CakeHooker.BeforeHookCallback cb = invokeBefore(4, 0, 0, 0, -1, "PKG", -99);
        assertFalse(cb.isSkipped());
    }

    @Test
    public void beforeCallbackStillSkipsUnmatchedPacketEventsForUnknownUid() throws Exception {
        CakeHooker.BeforeHookCallback wrongCode = invokeBefore(4, 0, 0, 0, -1, "PKG", 0);
        assertTrue(wrongCode.isSkipped());
        assertNull(wrongCode.getSkipResult());

        CakeHooker.BeforeHookCallback disableHans = invokeBefore(4, 0, 0, 0, -1, "disablehans", -99);
        assertTrue(disableHans.isSkipped());
        assertNull(disableHans.getSkipResult());
    }

    private static CakeHooker.BeforeHookCallback invokeBefore(Object... callArgs) throws Exception {
        ClassLoader cl = HansKernelUnfreezeHookTest.class.getClassLoader();
        HookTarget[] targets = HansKernelUnfreezeHook.targetsFor(HansManagerStub.class.getName());
        assertEquals(1, targets.length);
        List<Executable> execs = HookTargetTestAccess.resolve(targets[0], cl);
        assertEquals(1, execs.size());
        Executable exec = execs.get(0);
        CakeHooker.Callback callback = HookTargetTestAccess.callbackFor(targets[0], exec);

        XposedInterface.Chain chain = (XposedInterface.Chain) Proxy.newProxyInstance(
                cl,
                new Class<?>[]{XposedInterface.Chain.class},
                (proxy, method, args) -> {
                    if ("getArgs".equals(method.getName())) return Arrays.asList(callArgs);
                    if ("getExecutable".equals(method.getName())) return exec;
                    return null;
                });
        CakeHooker.BeforeHookCallback cb = new CakeHooker.BeforeHookCallback(chain);
        callback.call(cb);
        return cb;
    }
}
