package io.github.adkimsm.cirno.hooks.android.wakelock;

import android.os.Build;
import android.os.IBinder;
import android.os.WorkSource;

import io.github.adkimsm.cirno.configs.checkers.AppConfigs;
import io.github.adkimsm.cirno.reflect.CakeHooker;
import io.github.adkimsm.cirno.entity.AppRecord;
import io.github.adkimsm.cirno.framework.HookTarget;
import io.github.adkimsm.cirno.framework.MethodHook;
import io.github.adkimsm.cirno.services.AppService;
import io.github.adkimsm.cirno.utils.PKGUtils;
import io.github.adkimsm.cirno.utils.SystemChecker;

public class WakeLockHook extends MethodHook {
    public WakeLockHook(ClassLoader classLoader) {
        super(classLoader);
    }

    @Override
    protected HookTarget[] getTargets() {
        Object[] params = targetParams();
        if (params == null)
            return new HookTarget[0];
        return new HookTarget[] {
                HookTarget.method(targetClass(), targetMethod(), params,
                        targetCallback(SystemChecker.isSamsung(classLoader) && Build.VERSION.SDK_INT >= 37 ? 1 : 0))
        };
    }

    private String targetClass() {
        return "com.android.server.power.PowerManagerService";
    }

    private String targetMethod() {
        return SystemChecker.isSamsung(classLoader) && Build.VERSION.SDK_INT >= 37
                ? "-$$Nest$macquireWakeLockInternal" : "acquireWakeLockInternal";
    }

    private Object[] targetParams() {
        if (SystemChecker.isSamsung(classLoader) && Build.VERSION.SDK_INT >= 37)
            return new Object[]{targetClass(), IBinder.class, int.class, int.class, String.class, String.class,
                    WorkSource.class, String.class, int.class, int.class, "android.os.IWakeLockCallback", boolean.class};
        if (SystemChecker.isSamsung(classLoader) && Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
            return new Object[] { IBinder.class, int.class, int.class, String.class, String.class, WorkSource.class,
                    String.class, int.class, int.class, "android.os.IWakeLockCallback", boolean.class };
        if (Build.VERSION.SDK_INT > Build.VERSION_CODES.S_V2)
            return new Object[] { IBinder.class, int.class, int.class, String.class, String.class, WorkSource.class,
                    String.class, int.class, int.class, "android.os.IWakeLockCallback" };
        return new Object[] { IBinder.class, int.class, int.class, String.class, String.class, WorkSource.class,
                String.class, int.class, int.class };
    }

    private CakeHooker.Callback targetCallback(int offset) {
        return new CakeHooker.Callback() {
            @Override
            public void call(CakeHooker.BeforeHookCallback callback) {
                String packageName = (String) callback.getArgs()[4 + offset];
                int uid = (int) callback.getArgs()[7 + offset];

                AppRecord appRecord = AppService.get(packageName, PKGUtils.getUserId(uid));
                if (appRecord == null)
                    return;

                if (appRecord.isFrozen()
                        && !AppConfigs.isNetworkMessageAllowed(packageName, PKGUtils.getUserId(uid)))
                    callback.returnAndSkip(null);
            }
        };
    }
}
