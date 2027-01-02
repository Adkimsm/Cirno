package io.github.adkimsm.cirno.hooks.android.process;

import android.os.Build;

import io.github.adkimsm.cirno.framework.HookTarget;
import io.github.adkimsm.cirno.framework.MethodHook;
import io.github.adkimsm.cirno.entity.AppRecord;
import io.github.adkimsm.cirno.reflect.CakeHooker;
import io.github.adkimsm.cirno.services.MonitorBinderHub;
import io.github.adkimsm.cirno.services.ProcessService;
import io.github.adkimsm.cirno.utils.SystemChecker;

public class ProcessRemoveHook extends MethodHook {
    public ProcessRemoveHook(ClassLoader classLoader) {
        super(classLoader);
    }

    @Override
    protected HookTarget[] getTargets() {
        return new HookTarget[] {
                HookTarget.methodWithFallback("com.android.server.am.ProcessList", "removeProcessNameLocked",
                        new Object[]{String.class, int.class, "com.android.server.am.ProcessRecord"},
                        SystemChecker.isSamsung(classLoader) && Build.VERSION.SDK_INT >= 37
                                ? new Object[]{int.class, "com.android.server.am.ProcessRecord", String.class} : null, new CakeHooker.Callback() {
            @Override
            public void call(CakeHooker.BeforeHookCallback callback) {
                Object[] args = callback.getArgs();
                boolean uidFirst = args[0] instanceof Integer;
                String name = (String) args[uidFirst ? 2 : 0];
                int uid = (int) args[uidFirst ? 0 : 1];
                Object systemProcessRecord = args[uidFirst ? 1 : 2];
                
                AppRecord appRecord = ProcessService.removeProcessRecord(name, uid, systemProcessRecord);
                
                if (systemProcessRecord != null) {
                    try {
                        int pid = io.github.adkimsm.cirno.reflect.CakeReflection.getIntField(systemProcessRecord, "mPid");
                        MonitorBinderHub.onProcessRemoved(pid);
                    } catch (Throwable ignored) {
                    }
                }
            }
        })
        };
    }

}
