package nep.timeline.cirno.hooks.android.process;

import android.os.Build;

import nep.timeline.cirno.framework.HookTarget;
import nep.timeline.cirno.framework.MethodHook;
import nep.timeline.cirno.entity.AppRecord;
import nep.timeline.cirno.reflect.CakeHooker;
import nep.timeline.cirno.services.MonitorBinderHub;
import nep.timeline.cirno.services.ProcessService;
import nep.timeline.cirno.utils.SystemChecker;

public class ProcessRemoveHook extends MethodHook {
    public ProcessRemoveHook(ClassLoader classLoader) {
        super(classLoader, "跟踪进程移除");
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
                
                AppRecord appRecord = ProcessService.removeProcessRecord(name, uid);
                
                if (systemProcessRecord != null) {
                    try {
                        int pid = nep.timeline.cirno.reflect.CakeReflection.getIntField(systemProcessRecord, "mPid");
                        MonitorBinderHub.onProcessRemoved(pid);
                    } catch (Throwable ignored) {
                    }
                }
            }
        })
        };
    }

}
