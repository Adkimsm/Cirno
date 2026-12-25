package io.github.adkimsm.cirno.hooks.android.binder;

import io.github.adkimsm.cirno.reflect.CakeHooker;
import io.github.adkimsm.cirno.framework.HookTarget;
import io.github.adkimsm.cirno.framework.MethodHook;
import io.github.adkimsm.cirno.hooks.android.freeze.FreezeBackend;
import io.github.adkimsm.cirno.services.FreezerService;
import io.github.adkimsm.cirno.utils.SystemChecker;

public class MilletBinderTransHook extends MethodHook {
    private static final long TEMP_UNFREEZE_INTERVAL_MS = 3000L;
    private static final String TARGET_CLASS = "com.miui.server.greeze.GreezeManagerService";
    private static final String TARGET_METHOD = "reportBinderTrans";
    private static final Object[] PARAMS_9 = new Object[]{
            int.class, int.class, int.class, int.class, int.class,
            boolean.class, long.class, int.class, int.class
    };
    private static final Object[] PARAMS_8 = new Object[]{
            int.class, int.class, int.class, int.class, int.class,
            boolean.class, long.class, int.class
    };

    public MilletBinderTransHook(ClassLoader classLoader) {
        super(classLoader);
    }

    @Override
    protected HookTarget[] getTargets() {
        return targetsFor(TARGET_CLASS);
    }

    public HookTarget[] targetsFor(String greezeClass) {
        return new HookTarget[] {
                HookTarget.methodWithFallback(greezeClass, TARGET_METHOD, PARAMS_9, PARAMS_8, targetCallback())
        };
    }

    private CakeHooker.Callback targetCallback() {
        return new CakeHooker.Callback() {
            @Override
            public void call(CakeHooker.BeforeHookCallback callback) {
                if (!FreezeBackend.shouldHandleMilletEvents())
                    return;

                boolean isOneway = (boolean) callback.getArgs()[5];
                if (!isOneway) {
                    int dstUid = (int) callback.getArgs()[0];
                    FreezerService.temporaryUnfreezeIfNeed(dstUid, "Millet Binder", TEMP_UNFREEZE_INTERVAL_MS);
                }
                callback.returnAndSkip(null);
            }
        };
    }

    @Override
    public boolean isIgnoreError() {
        return !SystemChecker.isXiaomi(classLoader);
    }
}
