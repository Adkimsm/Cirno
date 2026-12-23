package io.github.adkimsm.cirno.hooks.android.xiaomi;

import io.github.adkimsm.cirno.framework.HookTarget;
import io.github.adkimsm.cirno.framework.MethodHook;
import io.github.adkimsm.cirno.log.Log;
import io.github.adkimsm.cirno.reflect.CakeHooker;
import io.github.adkimsm.cirno.reflect.CakeReflection;
import io.github.adkimsm.cirno.utils.ReflectUtils;
import io.github.adkimsm.cirno.utils.SystemChecker;

public class MilletMonitorHook extends MethodHook {
    private static final int MILLET_MONITOR_ALL = 0x7;

    public MilletMonitorHook(ClassLoader classLoader) {
        super(classLoader);
    }

    @Override
    protected HookTarget[] getTargets() {
        Object[] params = targetParams();
        if (params == null)
            return new HookTarget[0];
        return new HookTarget[] {
                HookTarget.method(targetClass(), targetMethod(), params, targetCallback())
        };
    }

    private String targetClass() {
        return "com.miui.server.greeze.GreezeManagerService";
    }

    private String targetMethod() {
        return "registerMonitor";
    }

    private Object[] targetParams() {
        try {
            Class<?> tokenClass = Class.forName("miui.greeze.IMonitorToken", false, classLoader);
            return new Object[]{tokenClass, int.class};
        } catch (Throwable t) {
            return ReflectUtils.findParameterTypesOrDefault(
                    CakeReflection.findClassIfExists(targetClass(), classLoader),
                    targetMethod(),
                    Object.class,
                    int.class);
        }
    }

    private CakeHooker.Callback targetCallback() {
        return new CakeHooker.Callback() {
            @Override
            public void call(CakeHooker.AfterHookCallback callback) {
                try {
                    CakeReflection.setIntField(callback.getThisObject(), "mRegisteredMonitor", MILLET_MONITOR_ALL);
                    Log.i("mRegisteredMonitor 已强制设为 ALL(7)");
                } catch (Throwable t) {
                    Log.e("设置 mRegisteredMonitor 失败", t);
                }
            }
        };
    }

    @Override
    public boolean isIgnoreError() {
        return !SystemChecker.isXiaomi(classLoader);
    }
}
