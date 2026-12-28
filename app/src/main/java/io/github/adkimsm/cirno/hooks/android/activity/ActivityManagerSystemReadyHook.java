package io.github.adkimsm.cirno.hooks.android.activity;

import android.os.Build;

import io.github.adkimsm.cirno.handlers.NotificationExemptionHandler;
import io.github.adkimsm.cirno.rekernel.ReKernel;
import io.github.adkimsm.cirno.reflect.CakeHooker;
import io.github.adkimsm.cirno.reflect.CakeReflection;
import io.github.adkimsm.cirno.framework.HookTarget;
import io.github.adkimsm.cirno.framework.MethodHook;
import io.github.adkimsm.cirno.services.MonitorBinderHub;
import io.github.adkimsm.cirno.services.NetworkSpeedMonitor;
import io.github.adkimsm.cirno.services.NetworkStateMonitor;
import io.github.adkimsm.cirno.services.AudioPlaybackEvidence;
import io.github.adkimsm.cirno.services.AppService;
import io.github.adkimsm.cirno.utils.FrozenRW;
import io.github.adkimsm.cirno.utils.InputMethodData;
import io.github.adkimsm.cirno.utils.ReflectUtils;
import io.github.adkimsm.cirno.utils.SystemChecker;

public class ActivityManagerSystemReadyHook extends MethodHook {
    public ActivityManagerSystemReadyHook(ClassLoader classLoader) {
        super(classLoader);
    }

    @Override
    protected HookTarget[] getTargets() {
        String ams = "com.android.server.am.ActivityManagerService";
        Class<?> service = CakeReflection.findClassIfExists(ams, classLoader);
        Object[] params = ReflectUtils.findParameterTypesOrDefault(service, "systemReady", Runnable.class);
        if (SystemChecker.isSamsung(classLoader) && Build.VERSION.SDK_INT >= 37
                && service != null && CakeReflection.findMethodExactIfExists(service, "systemReady", params) == null) {
            java.lang.reflect.Method candidate = null;
            for (java.lang.reflect.Method method : service.getDeclaredMethods()) {
                if (!method.getName().equals("systemReady") || method.getParameterCount() != 2) continue;
                Class<?>[] types = method.getParameterTypes();
                if (!Runnable.class.isAssignableFrom(types[0]) || !types[1].getName().equals("com.android.server.utils.TimingsTraceAndSlog")) continue;
                if (candidate != null) {
                    candidate = null;
                    break;
                }
                candidate = method;
            }
            if (candidate != null) params = candidate.getParameterTypes();
        }
        return new HookTarget[] {
                HookTarget.method(ams, "systemReady", params,
                        new CakeHooker.Callback() {
            @Override
            public void call(CakeHooker.AfterHookCallback callback) {
                FrozenRW.ensureFrozenCgroups();
                MonitorBinderHub.setBootCompleted();
                MonitorBinderHub.ensureBinderRegistered("ActivityManagerService.systemReady");
                NetworkSpeedMonitor.init();
                NetworkStateMonitor.init();
                ReKernel.syncMonitorNetApps();
                AudioPlaybackEvidence.refreshAll(AppService.getAllRecordsSnapshot());
                io.github.adkimsm.cirno.services.LocationEvidence.onSystemReady();
                io.github.adkimsm.cirno.services.RecordingEvidence.onSystemReady();
                io.github.adkimsm.cirno.services.ServiceExecutionEvidence.rebuildFromSystem();
                InputMethodData.initFromSettingsWithRetry();
                NotificationExemptionHandler.onSystemReady();
                io.github.adkimsm.cirno.master.AndroidHooks.completeComponentStartRecovery();
            }
        })
        };
    }

}
