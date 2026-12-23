package io.github.adkimsm.cirno.hooks.android.broadcast;

import android.content.Intent;
import android.os.Build;

import java.lang.reflect.Method;
import java.util.List;

import io.github.adkimsm.cirno.configs.checkers.AppConfigs;
import io.github.adkimsm.cirno.framework.HookTarget;
import io.github.adkimsm.cirno.framework.MethodHook;
import io.github.adkimsm.cirno.log.Log;
import io.github.adkimsm.cirno.reflect.CakeHooker;
import io.github.adkimsm.cirno.reflect.CakeReflection;
import io.github.adkimsm.cirno.services.FreezerService;
import io.github.adkimsm.cirno.services.ProcessService;
import io.github.adkimsm.cirno.threads.Handlers;
import io.github.adkimsm.cirno.utils.ReflectUtils;
import io.github.adkimsm.cirno.utils.SystemChecker;
import io.github.adkimsm.cirno.virtuals.ProcessRecord;

public class BroadcastSkipHook extends MethodHook {
    private static final String ACTION_FAIR_MEMORY_TRIM = "itgsa.intent.action.TRIM";
    private static final String ACTION_FAIR_MEMORY_KILL = "itgsa.intent.action.KILL";
    private static final long FAIR_MEMORY_UNFREEZE_INTERVAL_MS = 3000L;

    public BroadcastSkipHook(ClassLoader classLoader) {
        super(classLoader);
    }

    @Override
    protected HookTarget[] getTargets() {
        Object[] params = targetParams();
        if (params == null)
            return new HookTarget[0];
        return new HookTarget[] {
                HookTarget.resolve(targetClass() + "#" + targetMethod(),
                        classLoader -> {
                            Class<?> clazz = CakeReflection.findClassIfExists(targetClass(), classLoader);
                            if (clazz == null)
                                return List.of();

                            Method method = CakeReflection.findMethodExactIfExists(clazz, targetMethod(), params);
                            if (method == null && SystemChecker.isVivo(classLoader) && Build.VERSION.SDK_INT >= 36)
                                method = findVivoFallback(clazz);
                            return method == null ? List.of() : List.of(method);
                        },
                        executable -> targetCallback())
        };
    }

    private String targetClass() {
        return "com.android.server.am.BroadcastSkipPolicy";
    }

    private String targetMethod() {
        return "shouldSkipMessage";
    }

    private Object[] targetParams() {
        if (SystemChecker.isSamsung(classLoader) && Build.VERSION.SDK_INT >= 37)
            return new Object[]{"com.android.server.am.BroadcastRecord", Object.class, boolean.class};
        // vivo Android 16+: 6 参数版本 (BroadcastRecord, BroadcastFilter, boolean, boolean, int, IVivoBroadcastQueueModern)
        if (SystemChecker.isVivo(classLoader) && Build.VERSION.SDK_INT >= 36)
            return ReflectUtils.findParameterTypesOrDefault(
                    CakeReflection.findClassIfExists(targetClass(), classLoader),
                    targetMethod(), "com.android.server.am.BroadcastRecord", "com.android.server.am.BroadcastFilter", boolean.class, boolean.class, int.class, "com.android.server.am.IVivoBroadcastQueueModern");
        // vivo 旧版本: 5 参数版本 (BroadcastRecord, BroadcastFilter, boolean, int, IVivoBroadcastQueueModern)
        if (SystemChecker.isVivo(classLoader))
            return ReflectUtils.findParameterTypesOrDefault(
                    CakeReflection.findClassIfExists(targetClass(), classLoader),
                    targetMethod(), "com.android.server.am.BroadcastRecord", "com.android.server.am.BroadcastFilter", boolean.class, int.class, "com.android.server.am.IVivoBroadcastQueueModern");
        // Android 15+ 非 vivo: 3 参数版本 (BroadcastRecord, BroadcastFilter, boolean)
        if (Build.VERSION.SDK_INT >= 36)
            return ReflectUtils.findParameterTypesOrDefault(
                    CakeReflection.findClassIfExists(targetClass(), classLoader),
                    targetMethod(), "com.android.server.am.BroadcastRecord", "com.android.server.am.BroadcastFilter", boolean.class);
        // Android 14 及以下: 2 参数版本 (BroadcastRecord, BroadcastFilter)
        return ReflectUtils.findParameterTypesOrDefault(
                CakeReflection.findClassIfExists(targetClass(), classLoader),
                targetMethod(), "com.android.server.am.BroadcastRecord", "com.android.server.am.BroadcastFilter");
    }

    // 部分 vivo Android 16+ 机型只保留 5 参数版本 (BroadcastRecord, BroadcastFilter, boolean, int, IVivoBroadcastQueueModern)
    private Method findVivoFallback(Class<?> clazz) {
        Method method = CakeReflection.findMethodExactIfExists(
                clazz, targetMethod(), "com.android.server.am.BroadcastRecord", "com.android.server.am.BroadcastFilter", boolean.class, int.class, "com.android.server.am.IVivoBroadcastQueueModern");
        if (method == null || method.getReturnType() != String.class)
            return null;
        return method;
    }

    private CakeHooker.Callback targetCallback() {
        boolean samsungAndroid17 = SystemChecker.isSamsung(classLoader) && Build.VERSION.SDK_INT >= 37;
        Class<?> broadcastFilter = samsungAndroid17 ? CakeReflection.findClassIfExists("com.android.server.am.BroadcastFilter", classLoader) : null;
        return new CakeHooker.Callback() {
            @Override
            public void call(CakeHooker.AfterHookCallback callback) {
                try {
                    if (callback.result != null) {
                        return;
                    }

                    Object record = callback.getArgs()[0];
                    if (record == null) {
                        return;
                    }

                    Intent intent = (Intent) CakeReflection.getObjectField(record, "intent");
                    String action = intent == null ? null : intent.getAction();

                    Object filter = callback.getArgs()[1];
                    if (filter == null || (samsungAndroid17 && (broadcastFilter == null || !broadcastFilter.isInstance(filter)))) {
                        return;
                    }

                    if (isFairMemoryBroadcast(action)) {
                        postFairMemoryTemporaryUnfreeze(filter, action);
                    }

                    Object receiver = CakeReflection.getObjectField(filter, "receiverList");
                    if (receiver == null) {
                        return;
                    }

                    Object app = CakeReflection.getObjectField(receiver, "app");
                    if (app == null) {
                        return;
                    }

                    if (InteractionBroadcastHook.allowsRegisteredDelivery(record, filter, app, -1, false)) return;

                    ProcessRecord processRecord = ProcessService.getProcessRecord(app);
                    if (processRecord == null) {
                        return;
                    }

                    String packageName = processRecord.getPackageName();
                    int userId = processRecord.getUserId();
                    if (AppConfigs.isAutostartBlocked(packageName, userId)) {
                        callback.result = "Skipping deliver [Cirno]: autostart blocked";
                        return;
                    }

                    if (processRecord.isFrozen()) {
                        if (isFairMemoryBroadcast(action)) {
                            return;
                        }
                        callback.result = "Skipping deliver [Cirno]: frozen process";
                    }
                } catch (Exception e) {
                    Log.e("BroadcastSkipHook 处理失败", e);
                }
            }
        };
    }

    @Override
    public int getMinVersion() {
        return Build.VERSION_CODES.UPSIDE_DOWN_CAKE;
    }

    private static boolean isFairMemoryBroadcast(String action) {
        return ACTION_FAIR_MEMORY_TRIM.equals(action) || ACTION_FAIR_MEMORY_KILL.equals(action);
    }

    private static void postFairMemoryTemporaryUnfreeze(Object filter, String action) {
        Handlers.broadcast.post(() -> {
            try {
                Object receiver = CakeReflection.getObjectField(filter, "receiverList");
                if (receiver == null) {
                    return;
                }

                Object app = CakeReflection.getObjectField(receiver, "app");
                if (app == null) {
                    return;
                }

                ProcessRecord processRecord = ProcessService.getProcessRecord(app);
                if (processRecord == null || !processRecord.isFrozen()) {
                    return;
                }

                Log.d("FairMemory 广播临时解冻: action=" + action
                        + " pkg=" + processRecord.getPackageName()
                        + " process=" + processRecord.getProcessName()
                        + " userId=" + processRecord.getUserId());

                FreezerService.temporaryUnfreezeIfNeed(
                        processRecord.getPackageName(),
                        processRecord.getUserId(),
                        "FairMemory " + action,
                        FAIR_MEMORY_UNFREEZE_INTERVAL_MS
                );
            } catch (Throwable throwable) {
                Log.e("FairMemory 广播临时解冻失败", throwable);
            }
        });
    }
}
