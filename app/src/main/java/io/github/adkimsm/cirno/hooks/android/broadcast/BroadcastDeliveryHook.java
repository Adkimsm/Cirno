package io.github.adkimsm.cirno.hooks.android.broadcast;

import android.content.Intent;
import android.os.Build;

import java.lang.reflect.Field;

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
        Class<?> broadcastFilter = CakeReflection.findClassIfExists("com.android.server.am.BroadcastFilter", classLoader);
        Class<?> receiverList = CakeReflection.findClassIfExists("com.android.server.am.ReceiverList", classLoader);
        Field receiverListField = broadcastFilter == null ? null : CakeReflection.findFieldIfExists(broadcastFilter, "receiverList");
        Field appField = receiverList == null ? null : CakeReflection.findFieldIfExists(receiverList, "app");
        return CakeHooker.before(callback -> {
            Object record = callback.getArg(0);
            if (record == null)
                return;

            Object filter = callback.getArg(1);
            if (filter == null)
                return;

            Object receiver;
            Object app;
            try {
                receiver = receiverListField != null
                        ? receiverListField.get(filter)
                        : CakeReflection.getObjectField(filter, "receiverList");
                if (receiver == null)
                    return;

                app = appField != null
                        ? appField.get(receiver)
                        : CakeReflection.getObjectField(receiver, "app");
                if (app == null)
                    return;
            } catch (IllegalAccessException e) {
                receiver = CakeReflection.getObjectField(filter, "receiverList");
                if (receiver == null)
                    return;
                app = CakeReflection.getObjectField(receiver, "app");
                if (app == null)
                    return;
            }

            int index = (int) callback.getArg(3);
            if (InteractionBroadcastHook.allowsRegisteredDelivery(record, filter, app, index, true))
                return;

            ProcessRecord processRecord = ProcessService.getProcessRecord(app);
            if (processRecord == null)
                return;

            String packageName = processRecord.getPackageName();
            int userId = processRecord.getUserId();
            // BroadcastRecord 包装延迟到确认需要 skip 时才构造（此 hook 是广播分发最热路径）
            if (AppConfigs.isAutostartBlocked(packageName, userId)) {
                logSkippedBroadcast(record, callback, processRecord, "autostartBlocked");
                new BroadcastRecord(record).skippedDelivery(index);
                callback.returnAndSkip(null);
                return;
            }

            if (processRecord.isFrozen()) {
                logSkippedBroadcast(record, callback, processRecord, "frozen");
                new BroadcastRecord(record).skippedDelivery(index);
                callback.returnAndSkip(null);
            }
        });
    }

    private static void logSkippedBroadcast(Object record, CakeHooker.BeforeHookCallback callback, ProcessRecord processRecord, String reason) {
        try {
            Intent intent = (Intent) CakeReflection.getObjectField(record, "intent");
            String action = intent == null ? null : intent.getAction();
            int argCount = callback.getArgCount();
            boolean ordered = argCount > 2 && callback.getArg(2) instanceof Boolean b && b;
            int index = argCount > 3 && callback.getArg(3) instanceof Integer i ? i : -1;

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
