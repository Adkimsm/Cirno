package io.github.adkimsm.cirno.hooks.android.oom;

import io.github.adkimsm.cirno.configs.checkers.AppConfigs;
import io.github.adkimsm.cirno.framework.HookTarget;
import io.github.adkimsm.cirno.framework.MethodHook;
import io.github.adkimsm.cirno.reflect.CakeHooker;
import io.github.adkimsm.cirno.services.OomAdjService;

public class ProcessListOomAdjHook extends MethodHook {
    private static final String TARGET_CLASS = "com.android.server.am.ProcessList";
    private static final String TARGET_METHOD = "setOomAdj";

    public ProcessListOomAdjHook(ClassLoader classLoader) {
        super(classLoader);
    }

    @Override
    protected HookTarget[] getTargets() {
        return new HookTarget[] {
                HookTarget.overloads(
                        TARGET_CLASS,
                        TARGET_METHOD,
                        new Object[0][],
                        method -> method.getName().equals(TARGET_METHOD)
                                && method.getParameterTypes().length >= 3,
                        targetCallback())
        };
    }

    private CakeHooker.Callback targetCallback() {
        return CakeHooker.after(callback -> {
            if (!AppConfigs.hasAnyBackgroundOomAdj()) {
                return;
            }
            if (callback.getArgCount() < 3 || !(callback.getArg(0) instanceof Integer pid)) {
                return;
            }
            OomAdjService.applyForPidAsync(pid);
        });
    }

    @Override
    public boolean isIgnoreError() {
        return true;
    }
}
