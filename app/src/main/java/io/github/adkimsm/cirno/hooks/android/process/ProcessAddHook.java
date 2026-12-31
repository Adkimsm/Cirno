package io.github.adkimsm.cirno.hooks.android.process;

import android.os.Build;

import io.github.adkimsm.cirno.GlobalVars;
import io.github.adkimsm.cirno.configs.checkers.AppConfigs;
import io.github.adkimsm.cirno.framework.HookTarget;
import io.github.adkimsm.cirno.framework.MethodHook;
import io.github.adkimsm.cirno.reflect.CakeHooker;
import io.github.adkimsm.cirno.services.MonitorBinderHub;
import io.github.adkimsm.cirno.services.NetworkSpeedMonitor;
import io.github.adkimsm.cirno.services.OomAdjService;
import io.github.adkimsm.cirno.services.ProcessService;
import io.github.adkimsm.cirno.virtuals.ProcessRecord;

public class ProcessAddHook extends MethodHook {
    public ProcessAddHook(ClassLoader classLoader) {
        super(classLoader);
    }

    @Override
    protected HookTarget[] getTargets() {
        HookTarget addProcessName = HookTarget.method("com.android.server.am.ProcessList", "addProcessNameLocked", new Object[]{"com.android.server.am.ProcessRecord"}, new CakeHooker.Callback() {
            @Override
            public void call(CakeHooker.AfterHookCallback callback) {
                Object record = callback.getArg(0);
                if (record == null)
                    return;
                ProcessRecord processRecord = ProcessService.addProcessRecord(record);
                MonitorBinderHub.onProcessAdded(record);
                if (!MonitorBinderHub.hasPublishedOnce()) {
                    MonitorBinderHub.ensureInitialBinderRegistered();
                }
                // addProcessRecord 对无法解析 AppRecord 的进程（如 "android" 系统进程）返回 null
                if (processRecord == null)
                    return;
                OomAdjService.applyForProcessAsync(processRecord);
                if (processRecord.getUserId() == 0 && GlobalVars.PACKAGE_NAME.equals(processRecord.getPackageName())) {
                    MonitorBinderHub.onManagerProcessStarted();
                }
            }
        });
        // addProcessNameLocked can run before the PID exists. Our addPidLocked
        // hook only covers API 31–36, so observe PID assignment directly on 37+.
        if (Build.VERSION.SDK_INT >= 37)
            return new HookTarget[]{addProcessName,
                    HookTarget.method("com.android.server.am.ProcessRecord", "setPid", new Object[]{int.class},
                            new CakeHooker.Callback() {
                        @Override public void call(CakeHooker.AfterHookCallback callback) {
                            if (callback.throwable != null) return;
                            int pid = (int) callback.getArg(0);
                            if (pid > 0) {
                                ProcessService.indexPid(callback.getThisObject(), pid);
                            }
                            if (!AppConfigs.hasAnyNetworkSpeedApps()) return;
                            ProcessRecord process = ProcessService.getProcessRecord(callback.getThisObject());
                            if (process != null && process.getSystemRecord() == callback.getThisObject())
                                NetworkSpeedMonitor.onProcessesChanged(process.peekAppRecord());
                        }
                    })};
        if (Build.VERSION.SDK_INT < 31)
            return new HookTarget[]{addProcessName};
        return new HookTarget[]{addProcessName,
                HookTarget.method("com.android.server.am.ActivityManagerService", "addPidLocked",
                        new Object[]{"com.android.server.am.ProcessRecord"}, new CakeHooker.Callback() {
                    @Override public void call(CakeHooker.AfterHookCallback callback) {
                        if (callback.throwable == null) ProcessService.onPidMapped(callback.getArg(0));
                    }
                })
        };
    }

}
