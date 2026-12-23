package io.github.adkimsm.cirno.hooks.android.vpn;

import android.net.NetworkInfo;

import io.github.adkimsm.cirno.reflect.CakeHooker;
import io.github.adkimsm.cirno.reflect.CakeReflection;
import io.github.adkimsm.cirno.entity.AppRecord;
import io.github.adkimsm.cirno.framework.HookTarget;
import io.github.adkimsm.cirno.framework.MethodHook;
import io.github.adkimsm.cirno.log.Log;
import io.github.adkimsm.cirno.services.AppService;
import io.github.adkimsm.cirno.services.FreezerService;
import io.github.adkimsm.cirno.threads.FreezerHandler;
import io.github.adkimsm.cirno.utils.PKGUtils;

public class VpnStateHook extends MethodHook {
    public VpnStateHook(ClassLoader classLoader) {
        super(classLoader);
    }

    @Override
    protected HookTarget[] getTargets() {
        return new HookTarget[] {
                HookTarget.method("com.android.server.connectivity.Vpn", "updateState", new Object[]{NetworkInfo.DetailedState.class, String.class}, new CakeHooker.Callback() {
            @Override
            public void call(CakeHooker.BeforeHookCallback callback) {
                String state = callback.getArgs()[0].toString();
                int uid = CakeReflection.getIntField(callback.getThisObject(), "mOwnerUID");
                String packageName = (String) CakeReflection.getObjectField(callback.getThisObject(), "mPackage");

                AppRecord appRecord = AppService.get(packageName, PKGUtils.getUserId(uid));
                if (appRecord != null) {
                    if (appRecord.isSystem())
                        return;

                    if ("CONNECTED".equals(state) && appRecord.getAppState().setVpn(true)) {
                        Log.d(appRecord.getPackageNameWithUser() + " 连接至VPN");
                        FreezerService.thaw(appRecord);
                    }

                    if (("DISCONNECTED".equals(state) || "FAILED".equals(state)) && appRecord.getAppState().setVpn(false)) {
                        Log.d(appRecord.getPackageNameWithUser() + " 从VPN断开连接");
                        FreezerHandler.sendFreezeMessageIgnoreMessages(appRecord);
                    }
                }
            }
        })
        };
    }

}
