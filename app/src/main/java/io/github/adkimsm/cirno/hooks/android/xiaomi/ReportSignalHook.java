package io.github.adkimsm.cirno.hooks.android.xiaomi;

import android.os.Process;

import io.github.adkimsm.cirno.reflect.CakeHooker;
import io.github.adkimsm.cirno.framework.HookTarget;
import io.github.adkimsm.cirno.framework.MethodHook;
import io.github.adkimsm.cirno.hooks.android.freeze.FreezeBackend;
import io.github.adkimsm.cirno.services.FreezerService;
import io.github.adkimsm.cirno.services.MonitorBinderHub;
import io.github.adkimsm.cirno.services.ProcessService;
import io.github.adkimsm.cirno.utils.SystemChecker;
import io.github.adkimsm.cirno.virtuals.ProcessRecord;

public class ReportSignalHook extends MethodHook {
    private static final long TEMP_UNFREEZE_INTERVAL_MS = 3000L;
    private static final String TARGET_CLASS = "com.miui.server.greeze.GreezeManagerService";
    private static final String TARGET_METHOD = "reportSignal";
    private static final Object[] PARAMS_4 = new Object[]{int.class, int.class, long.class, int.class};
    private static final Object[] PARAMS_3 = new Object[]{int.class, int.class, long.class};

    public ReportSignalHook(ClassLoader classLoader) {
        super(classLoader);
    }

    @Override
    protected HookTarget[] getTargets() {
        return targetsFor(TARGET_CLASS);
    }

    HookTarget[] targetsFor(String greezeClass) {
        return new HookTarget[] {
                HookTarget.methodWithFallback(greezeClass, TARGET_METHOD, PARAMS_4, PARAMS_3, new CakeHooker.Callback() {
            @Override
            public void call(CakeHooker.BeforeHookCallback callback) {
                if (!FreezeBackend.shouldHandleMilletEvents())
                    return;

                Object[] args = callback.getArgs();
                int pid = (int) args[1];
                if (pid > 0) {
                    ProcessRecord processRecord = ProcessService.getProcessRecordByPid(pid);
                    if (processRecord != null) {
                        if (isKillSignal(args)) {
                            if (ProcessService.removeProcessRecordWithoutThaw(processRecord, "MIUI Greeze reportSignal") != null)
                                MonitorBinderHub.onProcessRemoved(pid);
                        } else {
                            FreezerService.temporaryUnfreezeIfNeed(processRecord.getAppRecord(), "Millet 信号", TEMP_UNFREEZE_INTERVAL_MS);
                        }
                    }
                }
                callback.returnAndSkip(null);
            }
        })
        };
    }

    static boolean isKillSignal(Object[] args) {
        if (args == null || args.length < 4)
            return true;
        return args[3] instanceof Integer sig && sig == Process.SIGNAL_KILL;
    }

    @Override
    public boolean isIgnoreError() {
        return !SystemChecker.isXiaomi(classLoader);
    }
}
