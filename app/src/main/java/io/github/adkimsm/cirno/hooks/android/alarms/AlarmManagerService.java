package io.github.adkimsm.cirno.hooks.android.alarms;

import io.github.adkimsm.cirno.reflect.CakeHooker;
import io.github.adkimsm.cirno.reflect.CakeReflection;
import io.github.adkimsm.cirno.framework.HookTarget;
import io.github.adkimsm.cirno.framework.MethodHook;
import io.github.adkimsm.cirno.utils.ForceAppStandbyListener;

public class AlarmManagerService extends MethodHook {
    public AlarmManagerService(ClassLoader classLoader) {
        super(classLoader);
    }

    @Override
    protected HookTarget[] getTargets() {
        return new HookTarget[] {
                HookTarget.method("com.android.server.alarm.AlarmManagerService", "onBootPhase", new Object[]{int.class}, new CakeHooker.Callback() {
            @Override
            public void call(CakeHooker.BeforeHookCallback callback) {
                ForceAppStandbyListener.setInstance(CakeReflection.getObjectField(callback.getThisObject(), "mForceAppStandbyListener"));
            }
        })
        };
    }

}
