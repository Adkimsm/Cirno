package io.github.adkimsm.cirno.framework;

import java.lang.reflect.Executable;
import java.util.List;

import io.github.adkimsm.cirno.reflect.CakeHooker;

public final class HookTargetTestAccess {
    private HookTargetTestAccess() {
    }

    public static String label(HookTarget target) {
        return target.label();
    }

    public static List<Executable> resolve(HookTarget target, ClassLoader classLoader) throws Exception {
        try {
            return target.resolve(classLoader);
        } catch (Exception | Error e) {
            throw e;
        } catch (Throwable t) {
            throw new AssertionError(t);
        }
    }

    public static CakeHooker.Callback callbackFor(HookTarget target, Executable executable) {
        return target.callbackFor(executable);
    }
}
