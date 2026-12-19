package nep.timeline.cirno.framework;

import java.lang.reflect.Executable;
import java.lang.reflect.Proxy;
import java.util.List;

import io.github.libxposed.api.XposedInterface.HookHandle;
import org.junit.Test;

import static org.junit.Assert.*;

public class HookExecutableCoverageTest {
    static class Entries {
        void control() {}
        void dispatch() {}
        void receiver() {}
    }

    static class Hook extends MethodHook {
        Hook() { super(HookExecutableCoverageTest.class.getClassLoader(), "测试 Hook"); }
        @Override protected HookTarget[] getTargets() { return new HookTarget[0]; }
    }

    @SuppressWarnings("unchecked")
    private void attach(Hook hook, Executable executable) throws Exception {
        var field = MethodHook.class.getDeclaredField("handles");
        field.setAccessible(true);
        var handle = (HookHandle) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{HookHandle.class}, (proxy, method, args) -> {
                    if (method.getName().equals("getExecutable")) return executable;
                    throw new AssertionError("Unexpected handle call: " + method);
                });
        ((List<HookHandle>) field.get(hook)).add(handle);
    }

    @Test public void unrelatedSuccessfulControlsCannotCoverMissingDispatch() throws Exception {
        var hook = new Hook();
        attach(hook, Entries.class.getDeclaredMethod("control"));
        assertFalse(hook.isExecutableHooked(null));
        assertFalse(hook.isExecutableHooked(Entries.class.getDeclaredMethod("dispatch")));
        assertFalse(hook.isExecutableHooked(Entries.class.getDeclaredMethod("receiver")));
    }

    @Test public void eachRequiredBoundaryUsesActualHandleRatherThanTotalCount() throws Exception {
        var hook = new Hook();
        attach(hook, Entries.class.getDeclaredMethod("dispatch"));
        assertTrue(hook.isExecutableHooked(Entries.class.getDeclaredMethod("dispatch")));
        assertFalse(hook.isExecutableHooked(Entries.class.getDeclaredMethod("receiver")));
        attach(hook, Entries.class.getDeclaredMethod("receiver"));
        assertTrue(hook.isExecutableHooked(Entries.class.getDeclaredMethod("receiver")));
        assertFalse(hook.isExecutableHooked(Entries.class.getDeclaredMethod("control")));
    }
}
