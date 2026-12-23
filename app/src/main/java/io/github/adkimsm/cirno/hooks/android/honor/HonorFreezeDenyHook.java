package io.github.adkimsm.cirno.hooks.android.honor;

import io.github.adkimsm.cirno.framework.HookTarget;
import io.github.adkimsm.cirno.framework.MethodHook;
import io.github.adkimsm.cirno.reflect.CakeHooker;
import io.github.adkimsm.cirno.utils.SystemChecker;

/**
 * 从源头拒绝荣耀 MagicOS 的 HnFreezerController 冻结/解冻请求。
 *
 * <p>荣耀设备上 com.hihonor.iaware 会通过 Binder 驱动 system_server 内的
 * {@code com.android.server.am.HnFreezerController} 调用 {@code setProcessFrozen}，
 * 随时将 Cirno 已冻结进程的 cgroup.freeze 覆写回 0（解冻）或与 Cirno 抢写冻结状态。
 *
 * <p>与 {@code VivoFreezeDenyHook} 一致，本 hook 为荣耀设备常驻行为，与冻结后端无关：
 * 切换 Re-Kernel / nkBinder 时不卸载，始终阻止荣耀自带冻结器干扰 cgroup v2。
 */
public class HonorFreezeDenyHook extends MethodHook {
    private static final String HN_FREEZER_CONTROLLER = "com.android.server.am.HnFreezerController";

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
                HookTarget.method(HN_FREEZER_CONTROLLER, "freeze",
                        new Object[]{int.class, int.class}, skipZeroLong),
                HookTarget.method(HN_FREEZER_CONTROLLER, "unfreeze",
                        new Object[]{int.class, int.class}, skipZeroLong),
                HookTarget.method(HN_FREEZER_CONTROLLER, "setProcessFrozen",
                        new Object[]{int.class, int.class, boolean.class}, skipZeroInt),
                HookTarget.method(HN_FREEZER_CONTROLLER, "setProcessUnfrozenForced",
                        new Object[]{int.class, int.class}, skipZeroInt),
                HookTarget.method(HN_FREEZER_CONTROLLER, "setAllProcessUnfrozenForced",
                        new Object[]{}, skipVoid)
        };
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
