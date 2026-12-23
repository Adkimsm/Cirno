package io.github.adkimsm.cirno.hooks.android.broadcast;

import android.content.Intent;
import android.os.Build;

import io.github.adkimsm.cirno.configs.checkers.AppConfigs;
import io.github.adkimsm.cirno.reflect.CakeHooker;
import io.github.adkimsm.cirno.reflect.CakeReflection;
import io.github.adkimsm.cirno.framework.HookTarget;
import io.github.adkimsm.cirno.framework.MethodHook;
import io.github.adkimsm.cirno.log.Log;
import io.github.adkimsm.cirno.services.ProcessService;
import io.github.adkimsm.cirno.utils.SystemChecker;
import io.github.adkimsm.cirno.virtuals.BroadcastRecord;
import io.github.adkimsm.cirno.virtuals.ProcessRecord;

public class BroadcastDeliveryHook extends MethodHook {
    public BroadcastDeliveryHook(ClassLoader classLoader) {
        super(classLoader);
    }

    @Override
    protected HookTarget[] getTargets() {
        Object[] params = targetParams();
        if (params == null)
            return new HookTarget[0];
        return new HookTarget[] {
                HookTarget.method(targetClass(), targetMethod(), params, targetCallback())
        };
    }

    private String targetClass() {
        return (Build.VERSION.SDK_INT > Build.VERSION_CODES.TIRAMISU) ? "com.android.server.am.BroadcastQueueImpl" : "com.android.server.am.BroadcastQueue";
    }

    private String targetMethod() {
        return "deliverToRegisteredReceiverLocked";
    }

    private Object[] targetParams() {
        if (SystemChecker.isHuawei(classLoader))
            return new Object[]{"com.android.server.am.BroadcastRecord", "com.android.server.am.BroadcastFilter", boolean.class, int.class, "com.android.server.am.BroadcastRecordEx"};

        return new Object[]{"com.android.server.am.BroadcastRecord", "com.android.server.am.BroadcastFilter", boolean.class, int.class};
    }

    private CakeHooker.Callback targetCallback() {
        return new CakeHooker.Callback() {
            @Override
            public void call(CakeHooker.BeforeHookCallback callback) {
                Object record = callback.getArgs()[0];
                if (record == null)
                    return;

                Object filter = callback.getArgs()[1];
                if (filter == null)
                    return;

                Object receiver = CakeReflection.getObjectField(filter, "receiverList");
                if (receiver == null)
                    return;

                Object app = CakeReflection.getObjectField(receiver, "app");
                if (app == null)
                    return;

                if (InteractionBroadcastHook.allowsRegisteredDelivery(record, filter, app, (int) callback.getArgs()[3], true))
                    return;

                ProcessRecord processRecord = ProcessService.getProcessRecord(app);
                if (processRecord == null)
                    return;

                String packageName = processRecord.getPackageName();
                int userId = processRecord.getUserId();
                // BroadcastRecord 包装延迟到确认需要 skip 时才构造（此 hook 是广播分发最热路径）
                if (AppConfigs.isAutostartBlocked(packageName, userId)) {
                    logSkippedBroadcast(record, callback.getArgs(), processRecord, "autostartBlocked");
                    new BroadcastRecord(record).skippedDelivery((int) callback.getArgs()[3]);
                    callback.returnAndSkip(null);
                    return;
                }

                if (processRecord.isFrozen()) {
                    logSkippedBroadcast(record, callback.getArgs(), processRecord, "frozen");
                    new BroadcastRecord(record).skippedDelivery((int) callback.getArgs()[3]);
                    callback.returnAndSkip(null);
                }
            }
        };
    }

    private static void logSkippedBroadcast(Object record, Object[] args, ProcessRecord processRecord, String reason) {
        try {
            Intent intent = (Intent) CakeReflection.getObjectField(record, "intent");
            String action = intent == null ? null : intent.getAction();
            boolean ordered = args.length > 2 && args[2] instanceof Boolean && (boolean) args[2];
            int index = args.length > 3 && args[3] instanceof Integer ? (int) args[3] : -1;

            Log.d("BroadcastDeliveryHook skip: action=" + action
                    + " ordered=" + ordered
                    + " index=" + index
                    + " pkg=" + processRecord.getPackageName()
                    + " process=" + processRecord.getProcessName()
                    + " userId=" + processRecord.getUserId()
                    + " reason=" + reason);
        } catch (Throwable e) {
            Log.d("BroadcastDeliveryHook skip log failed", e);
        }
    }
}
