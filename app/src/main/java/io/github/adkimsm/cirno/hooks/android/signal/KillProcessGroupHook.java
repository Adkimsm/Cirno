package io.github.adkimsm.cirno.hooks.android.signal;

import android.os.Process;

import io.github.adkimsm.cirno.framework.HookTarget;
import io.github.adkimsm.cirno.framework.MethodHook;
import io.github.adkimsm.cirno.reflect.CakeHooker;
import io.github.adkimsm.cirno.utils.FrozenRW;

public class KillProcessGroupHook extends MethodHook {
    public KillProcessGroupHook(ClassLoader classLoader) {
        super(classLoader);
    }

    @Override
    protected HookTarget[] getTargets() {
        return new HookTarget[] {
                HookTarget.method(Process.class.getTypeName(), "killProcessGroup",
                        new Object[]{int.class, int.class}, new CakeHooker.Callback() {
                    @Override
                    public void call(CakeHooker.BeforeHookCallback callback) {
                        int uid = (int) callback.getArgs()[0];
                        int pid = (int) callback.getArgs()[1];
                        FrozenRW.restoreProcessGroupBeforeKill(uid, pid);
                    }
                })
        };
    }
}
