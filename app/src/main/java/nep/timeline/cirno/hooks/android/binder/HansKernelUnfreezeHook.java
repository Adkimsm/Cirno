package nep.timeline.cirno.hooks.android.binder;

import java.util.List;

import nep.timeline.cirno.configs.checkers.AppConfigs;
import nep.timeline.cirno.entity.AppRecord;
import nep.timeline.cirno.reflect.CakeHooker;
import nep.timeline.cirno.framework.HookTarget;
import nep.timeline.cirno.framework.MethodHook;
import nep.timeline.cirno.hooks.android.freeze.FreezeBackend;
import nep.timeline.cirno.log.Log;
import nep.timeline.cirno.rekernel.ReKernelFailureWarnings;
import nep.timeline.cirno.services.AppService;
import nep.timeline.cirno.services.FreezerService;
import nep.timeline.cirno.services.MonitorBinderHub;
import nep.timeline.cirno.services.ProcessService;
import nep.timeline.cirno.utils.SystemChecker;
import nep.timeline.cirno.virtuals.ProcessRecord;

public class HansKernelUnfreezeHook extends MethodHook {
    private static final int BINDER_SYNC_TYPE = 1;
    private static final int SIGNAL_TYPE = 3;
    private static final int PACKET_TYPE = 4;
    private static final long TEMP_UNFREEZE_INTERVAL_MS = 3000L;

    public HansKernelUnfreezeHook(ClassLoader classLoader) {
        super(classLoader, "跟踪 Hans 内核解冻事件");
    }

    @Override
    protected void onHooked() {
        ReKernelFailureWarnings.onBackendAvailable();
        Log.i("成功Hook Hans");
    }

    @Override
    protected HookTarget[] getTargets() {
        return new HookTarget[] {
                HookTarget.method("com.android.server.am.OplusHansManager", "unfreezeForKernel", new Object[]{int.class, int.class, int.class, int.class, int.class, String.class, int.class}, new CakeHooker.Callback() {
            @Override
            public void call(CakeHooker.BeforeHookCallback callback) {
                if (!FreezeBackend.shouldHandleHansEvents())
                    return;

                int type = (int) callback.getArgs()[0];
                int targetPid = (int) callback.getArgs()[3];
                int targetUid = (int) callback.getArgs()[4];
                int code = (int) callback.getArgs()[6];

                switch (type) {
                    case BINDER_SYNC_TYPE -> FreezerService.temporaryUnfreezeIfNeed(targetUid, "Binder", TEMP_UNFREEZE_INTERVAL_MS);
                    case SIGNAL_TYPE -> {
                        if (!isHandledSignal(code))
                            return;
                        ProcessRecord processRecord = ProcessService.getProcessRecordByPid(targetPid);
                        if (processRecord == null)
                            return;
                        if (ProcessService.removeProcessRecordWithoutThaw(processRecord, "HansKernel Signal(signal=" + code + ")") != null)
                            MonitorBinderHub.onProcessRemoved(targetPid);
                    }
                    case PACKET_TYPE -> {
                        List<AppRecord> appRecords = AppService.getByUid(targetUid);
                        if (appRecords.isEmpty()) {
                            callback.returnAndSkip(null);
                            return;
                        }

                        boolean allowed = false;
                        for (AppRecord appRecord : appRecords) {
                            if (appRecord == null)
                                continue;

                            boolean networkMessageAllowed = AppConfigs.isNetworkMessageAllowed(
                                appRecord.getPackageName(),
                                appRecord.getUserId()
                            );
                            if (!networkMessageAllowed)
                                continue;

                            allowed = true;
                            FreezerService.temporaryUnfreezeIfNeed(appRecord, "HansKernel Packet", TEMP_UNFREEZE_INTERVAL_MS);
                        }

                        if (!allowed)
                            callback.returnAndSkip(null);
                    }
                }
            }
        })
        };
    }

    private static boolean isHandledSignal(int code) {
        return code == 9 || code == 15 || code == 6 || code == 3;
    }

    @Override
    public boolean isIgnoreError() {
        return !SystemChecker.isOplus(classLoader);
    }
}
