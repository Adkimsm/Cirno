package nep.timeline.cirno.hooks.android.activity;

import android.os.Build;

import nep.timeline.cirno.reflect.CakeHooker;
import nep.timeline.cirno.reflect.CakeReflection;
import nep.timeline.cirno.framework.HookTarget;
import nep.timeline.cirno.framework.MethodHook;
import nep.timeline.cirno.services.ActivityManagerService;
import nep.timeline.cirno.services.MonitorBinderHub;
import nep.timeline.cirno.utils.SystemChecker;

public class ActivityManagerServiceHook extends MethodHook {
    public ActivityManagerServiceHook(ClassLoader classLoader) {
        super(classLoader, "监听系统服务管理器");
    }

    @Override
    protected HookTarget[] getTargets() {
        String ams = "com.android.server.am.ActivityManagerService";
        Class<?> serviceClass = CakeReflection.findClassIfExists(ams, classLoader);
        if (SystemChecker.isSamsung(classLoader) && Build.VERSION.SDK_INT >= 37
                && serviceClass != null && CakeReflection.findMethodExactIfExists(serviceClass, "setSystemProcess") == null) {
            return new HookTarget[]{HookTarget.method(ams + "$Lifecycle", "onStart", new Object[0], new CakeHooker.Callback() {
                @Override
                public void call(CakeHooker.BeforeHookCallback callback) {
                    ActivityManagerService.setInstance(CakeReflection.getObjectField(callback.getThisObject(), "mService"));
                }
            })};
        }
        return new HookTarget[] {
                HookTarget.method(ams, "setSystemProcess", new Object[0], new CakeHooker.Callback() {
            @Override
            public void call(CakeHooker.BeforeHookCallback callback) {
                ActivityManagerService.setInstance(callback.getThisObject());
            }

            @Override
            public void call(CakeHooker.AfterHookCallback callback) {
                MonitorBinderHub.ensureBinderRegistered("ActivityManagerService.setSystemProcess");
            }
        })
        };
    }

}
