package nep.timeline.cirno.hooks.android.activity;

import android.os.Build;

import nep.timeline.cirno.handlers.NotificationExemptionHandler;
import nep.timeline.cirno.reflect.CakeHooker;
import nep.timeline.cirno.reflect.CakeReflection;
import nep.timeline.cirno.framework.HookTarget;
import nep.timeline.cirno.framework.MethodHook;
import nep.timeline.cirno.services.MonitorBinderHub;
import nep.timeline.cirno.services.NetworkSpeedMonitor;
import nep.timeline.cirno.services.NetworkStateMonitor;
import nep.timeline.cirno.services.AudioPlaybackEvidence;
import nep.timeline.cirno.services.AppService;
import nep.timeline.cirno.utils.FrozenRW;
import nep.timeline.cirno.utils.InputMethodData;
import nep.timeline.cirno.utils.ReflectUtils;
import nep.timeline.cirno.utils.SystemChecker;

public class ActivityManagerSystemReadyHook extends MethodHook {
    public ActivityManagerSystemReadyHook(ClassLoader classLoader) {
        super(classLoader, "初始化系统就绪后的冻结环境");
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
                AudioPlaybackEvidence.refreshAll(AppService.getAllRecordsSnapshot());
                nep.timeline.cirno.services.LocationEvidence.onSystemReady();
                nep.timeline.cirno.services.RecordingEvidence.onSystemReady();
                nep.timeline.cirno.services.ServiceExecutionEvidence.rebuildFromSystem();
                InputMethodData.initFromSettingsWithRetry();
                NotificationExemptionHandler.onSystemReady();
                nep.timeline.cirno.master.AndroidHooks.completeComponentStartRecovery();
            }
        })
        };
    }

}
