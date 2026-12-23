package io.github.adkimsm.cirno.hooks.android.anr;

import io.github.adkimsm.cirno.reflect.CakeHooker;
import io.github.adkimsm.cirno.reflect.CakeReflection;
import io.github.adkimsm.cirno.framework.HookTarget;
import io.github.adkimsm.cirno.framework.MethodHook;
import io.github.adkimsm.cirno.utils.AnrHelper;

public class ANRHook extends MethodHook {
    public ANRHook(ClassLoader classLoader) {
        super(classLoader);
    }

    @Override
    protected HookTarget[] getTargets() {
        return new HookTarget[] {
                HookTarget.method("com.android.server.am.AnrHelper$AnrRecord", "appNotResponding", new Object[]{boolean.class}, new CakeHooker.Callback() {
            @Override
            public void call(CakeHooker.BeforeHookCallback callback) {
                Object app = CakeReflection.getObjectField(callback.getThisObject(), "mApp");
                if (app == null)
                    return;
                AnrHelper.processingAnr(callback, app);
            }
        })
        };
    }

}
