package io.github.adkimsm.cirno.hooks.android.activity;

import android.os.Build;

import io.github.adkimsm.cirno.reflect.CakeHooker;
import io.github.adkimsm.cirno.reflect.CakeReflection;
import io.github.adkimsm.cirno.framework.HookTarget;
import io.github.adkimsm.cirno.framework.MethodHook;
import io.github.adkimsm.cirno.services.ActivityManagerService;
import io.github.adkimsm.cirno.services.MonitorBinderHub;
import io.github.adkimsm.cirno.utils.SystemChecker;

public class ActivityManagerServiceHook extends MethodHook {
    public ActivityManagerServiceHook(ClassLoader classLoader) {
        super(classLoader);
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
