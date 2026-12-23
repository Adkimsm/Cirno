package io.github.adkimsm.cirno.hooks.android.process;

import android.os.Build;

import io.github.adkimsm.cirno.configs.checkers.AppConfigs;
import io.github.adkimsm.cirno.framework.HookTarget;
import io.github.adkimsm.cirno.framework.MethodHook;
import io.github.adkimsm.cirno.reflect.CakeHooker;
import io.github.adkimsm.cirno.services.MonitorBinderHub;
import io.github.adkimsm.cirno.services.NetworkSpeedMonitor;
import io.github.adkimsm.cirno.services.OomAdjService;
import io.github.adkimsm.cirno.services.ProcessService;
import io.github.adkimsm.cirno.threads.Handlers;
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
                Object record = callback.getArgs()[0];
                if (record == null)
                    return;
                ProcessRecord processRecord = ProcessService.addProcessRecord(record);
                MonitorBinderHub.onProcessAdded(record);
                MonitorBinderHub.ensureBinderRegistered("ProcessList.addProcessNameLocked");
                // addProcessRecord 对无法解析 AppRecord 的进程（如 "android" 系统进程）返回 null
                if (processRecord == null)
                    return;
                OomAdjService.applyForProcessAsync(processRecord);
                if ("io.github.adkimsm.cirno".equals(processRecord.getPackageName())) {
                    Handlers.binder.postDelayed(() ->
                        MonitorBinderHub.ensureBinderRegistered("manager process started"), 300L);
                    Handlers.binder.postDelayed(() ->
                        MonitorBinderHub.ensureBinderRegistered("manager process started"), 1000L);
                    Handlers.binder.postDelayed(() ->
                        MonitorBinderHub.ensureBinderRegistered("manager process started"), 2000L);
                    Handlers.binder.postDelayed(() ->
                        MonitorBinderHub.ensureBinderRegistered("manager process started"), 3000L);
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
                            if (callback.throwable != null || !AppConfigs.hasAnyNetworkSpeedApps()) return;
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
                        if (callback.throwable == null) ProcessService.onPidMapped(callback.getArgs()[0]);
                    }
                })
        };
    }

}
