package io.github.adkimsm.cirno.hooks.android.battery;

import io.github.adkimsm.cirno.framework.HookTarget;
import io.github.adkimsm.cirno.framework.MethodHook;
import io.github.adkimsm.cirno.reflect.CakeHooker;
import io.github.adkimsm.cirno.services.BatteryOptimizationService;

public class DeviceIdleStartHook extends MethodHook {
    public DeviceIdleStartHook(ClassLoader classLoader) { super(classLoader); }

    @Override
    protected HookTarget[] getTargets() {
        return new HookTarget[] {
                HookTarget.method("com.android.server.DeviceIdleController", "onStart", new Object[0], new CakeHooker.Callback() {
            @Override public void call(CakeHooker.AfterHookCallback callback) {
                BatteryOptimizationService.setController(callback.getThisObject());
            }
        })
        };
    }

}
