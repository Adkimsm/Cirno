package io.github.adkimsm.cirno.hooks.android.binder;

import java.util.List;

import io.github.adkimsm.cirno.configs.checkers.AppConfigs;
import io.github.adkimsm.cirno.entity.AppRecord;
import io.github.adkimsm.cirno.reflect.CakeHooker;
import io.github.adkimsm.cirno.framework.HookTarget;
import io.github.adkimsm.cirno.framework.MethodHook;
import io.github.adkimsm.cirno.hooks.android.freeze.FreezeBackend;
import io.github.adkimsm.cirno.services.AppService;
import io.github.adkimsm.cirno.services.FreezerService;
import io.github.adkimsm.cirno.services.MonitorBinderHub;
import io.github.adkimsm.cirno.services.ProcessService;
import io.github.adkimsm.cirno.utils.SystemChecker;
import io.github.adkimsm.cirno.virtuals.ProcessRecord;

public class HansKernelUnfreezeHook extends MethodHook {
    static final String OPLUS_HANS_MANAGER = "com.android.server.am.OplusHansManager";
    private static final int BINDER_SYNC_TYPE = 1;
    private static final int SIGNAL_TYPE = 3;
    private static final int PACKET_TYPE = 4;
    private static final int KERNEL_CONFIG_UID = -1;
    private static final String KERNEL_CONFIG_RPC_NAME = "PKG";
    private static final int KERNEL_CONFIG_CODE = -99;
    private static final long TEMP_UNFREEZE_INTERVAL_MS = 3000L;

    public HansKernelUnfreezeHook(ClassLoader classLoader) {
        super(classLoader);
    }

    @Override
    protected HookTarget[] getTargets() {
        return targetsFor(OPLUS_HANS_MANAGER);
    }

    static HookTarget[] targetsFor(String hansManagerClass) {
        return new HookTarget[] {
                HookTarget.method(hansManagerClass, "unfreezeForKernel", new Object[]{int.class, int.class, int.class, int.class, int.class, String.class, int.class}, new CakeHooker.Callback() {
            @Override
            public void call(CakeHooker.BeforeHookCallback callback) {
                if (!FreezeBackend.shouldHandleHansEvents())
                    return;

                int type = (int) callback.getArgs()[0];
                int targetPid = (int) callback.getArgs()[3];
                int targetUid = (int) callback.getArgs()[4];
                String rpcName = (String) callback.getArgs()[5];
                int code = (int) callback.getArgs()[6];

                if (isKernelConfigControlMessage(targetUid, rpcName, code))
                    return;

                switch (type) {
                    case BINDER_SYNC_TYPE -> FreezerService.temporaryUnfreezeIfNeed(targetUid, "Hans Binder", TEMP_UNFREEZE_INTERVAL_MS);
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
                            FreezerService.temporaryUnfreezeIfNeed(appRecord, "Hans 网络包", TEMP_UNFREEZE_INTERVAL_MS);
                        }

                        if (!allowed)
                            callback.returnAndSkip(null);
                    }
                }
            }
        })
        };
    }

    static boolean isKernelConfigControlMessage(int targetUid, String rpcName, int code) {
        return targetUid == KERNEL_CONFIG_UID
                && KERNEL_CONFIG_RPC_NAME.equals(rpcName)
                && code == KERNEL_CONFIG_CODE;
    }

    private static boolean isHandledSignal(int code) {
        return code == 9 || code == 15 || code == 6 || code == 3;
    }

    @Override
    public boolean isIgnoreError() {
        return !SystemChecker.isOplus(classLoader);
    }
}
