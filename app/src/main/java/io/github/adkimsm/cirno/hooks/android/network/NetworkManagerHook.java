package io.github.adkimsm.cirno.hooks.android.network;

import android.os.Build;

import io.github.adkimsm.cirno.reflect.CakeHooker;
import io.github.adkimsm.cirno.framework.HookTarget;
import io.github.adkimsm.cirno.framework.MethodHook;
import io.github.adkimsm.cirno.services.NetworkManagementService;
import io.github.adkimsm.cirno.utils.SystemChecker;

public class NetworkManagerHook extends MethodHook {
    public NetworkManagerHook(ClassLoader classLoader) {
        super(classLoader);
    }

    @Override
    protected HookTarget[] getTargets() {
        boolean samsungAndroid17 = SystemChecker.isSamsung(classLoader) && Build.VERSION.SDK_INT >= 37;
        return new HookTarget[] {
                HookTarget.method((Build.VERSION.SDK_INT > Build.VERSION_CODES.TIRAMISU) ? "com.android.server.net.NetworkManagementService" : "com.android.server.NetworkManagementService", samsungAndroid17 ? "prepareNativeDaemon" : "systemReady", new Object[0], new CakeHooker.Callback() {
            @Override
            public void call(CakeHooker.AfterHookCallback callback) {
                NetworkManagementService.setInstance(callback.getThisObject(), classLoader);
            }
        })
        };
    }

}
