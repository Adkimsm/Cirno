package io.github.adkimsm.cirno.hooks.android.honor;

import java.lang.reflect.Method;
import java.util.List;

import io.github.adkimsm.cirno.framework.HookTarget;
import io.github.adkimsm.cirno.framework.MethodHook;
import io.github.adkimsm.cirno.reflect.CakeHooker;
import io.github.adkimsm.cirno.reflect.CakeReflection;
import io.github.adkimsm.cirno.utils.SystemChecker;

/**
 * 从源头拒绝荣耀 MagicOS 的 HnFreezerController 冻结/解冻与 PG Binder 冻结请求。
 *
 * <p>荣耀设备上 com.hihonor.iaware / powergenie 会通过 Binder 驱动 system_server 内的
 * {@code com.android.server.am.HnFreezerController} 调用 {@code setProcessFrozen}（及
 * {@code HwActivityManagerServiceEx.freezeBinder}），随时将 Cirno 已冻结进程的
 * cgroup.freeze 覆写回 0（解冻）或与 Cirno 抢写进程/Binder 冻结状态。
 *
 * <p>兼容 Android 17（MagicOS 新增 {@code IHnFrozenAppService$FreezerReason} 参数，且
 * {@code freeze}/{@code unfreeze} 返回值由 {@code long} 改为 {@code int}）与旧版签名。
 *
 * <p>与 {@code VivoFreezeDenyHook} 一致，本 hook 为荣耀设备常驻行为，与冻结后端无关：
 * 切换 Re-Kernel / nkBinder 时不卸载，始终阻止荣耀自带冻结器干扰 cgroup v2。
 */
public class HonorFreezeDenyHook extends MethodHook {
    private static final String HN_FREEZER_CONTROLLER = "com.android.server.am.HnFreezerController";
    private static final String FREEZER_REASON = "com.android.server.am.IHnFrozenAppService$FreezerReason";
    private static final String HW_AMS_EX = "com.android.server.am.HwActivityManagerServiceEx";

    public HonorFreezeDenyHook(ClassLoader classLoader) {
        super(classLoader);
    }

    @Override
    protected HookTarget[] getTargets() {
        if (!SystemChecker.isHonor(classLoader)) {
            return new HookTarget[0];
        }
        CakeHooker.Callback skipZeroInt = skipCallback(0);
        CakeHooker.Callback skipZeroLong = skipCallback(0L);
        CakeHooker.Callback skipVoid = skipCallback(null);
        return new HookTarget[] {
                methodWithReturnAwareFallback(HN_FREEZER_CONTROLLER, "freeze",
                        new Object[]{int.class, int.class, FREEZER_REASON, int[].class},
                        new Object[]{int.class, int.class},
                        skipZeroInt, skipZeroLong),
                methodWithReturnAwareFallback(HN_FREEZER_CONTROLLER, "unfreeze",
                        new Object[]{int.class, int.class, FREEZER_REASON, int[].class},
                        new Object[]{int.class, int.class},
                        skipZeroInt, skipZeroLong),
                HookTarget.methodWithFallback(HN_FREEZER_CONTROLLER, "setProcessFrozen",
                        new Object[]{int.class, int.class, boolean.class, FREEZER_REASON},
                        new Object[]{int.class, int.class, boolean.class}, skipZeroInt),
                HookTarget.methodWithFallback(HN_FREEZER_CONTROLLER, "setProcessUnfrozenForced",
                        new Object[]{int.class, int.class, FREEZER_REASON},
                        new Object[]{int.class, int.class}, skipZeroInt),
                HookTarget.methodWithFallback(HN_FREEZER_CONTROLLER, "setAllProcessUnfrozenForced",
                        new Object[]{FREEZER_REASON},
                        new Object[]{}, skipVoid),
                HookTarget.method(HW_AMS_EX, "freezeBinder",
                        new Object[]{int.class, boolean.class, int.class}, skipZeroInt)
        };
    }

    private static HookTarget methodWithReturnAwareFallback(String className, String methodName,
                                                            Object[] primary, Object[] fallback,
                                                            CakeHooker.Callback skipZeroInt,
                                                            CakeHooker.Callback skipZeroLong) {
        return HookTarget.resolve(className + "#" + methodName,
                classLoader -> {
                    Class<?> clazz = CakeReflection.findClassIfExists(className, classLoader);
                    if (clazz == null)
                        return List.of();
                    Method method = CakeReflection.findMethodExactIfExists(clazz, methodName, primary);
                    if (method == null && fallback != null)
                        method = CakeReflection.findMethodExactIfExists(clazz, methodName, fallback);
                    return method == null ? List.of() : List.of(method);
                },
                executable -> ((Method) executable).getReturnType() == long.class
                        ? skipZeroLong : skipZeroInt);
    }

    private static CakeHooker.Callback skipCallback(Object result) {
        return new CakeHooker.Callback() {
            @Override
            public void call(CakeHooker.BeforeHookCallback callback) {
                callback.returnAndSkip(result);
            }
        };
    }

    @Override
    public boolean isIgnoreError() {
        return !SystemChecker.isHonor(classLoader);
    }
}
