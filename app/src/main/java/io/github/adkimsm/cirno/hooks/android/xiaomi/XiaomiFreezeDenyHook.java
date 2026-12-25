package io.github.adkimsm.cirno.hooks.android.xiaomi;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

import io.github.adkimsm.cirno.framework.HookTarget;
import io.github.adkimsm.cirno.framework.MethodHook;
import io.github.adkimsm.cirno.reflect.CakeHooker;
import io.github.adkimsm.cirno.utils.SystemChecker;

/**
 * 从源头拦截小米 MIUI / HyperOS 原生 Greeze（Millet/Aurogon）与 SmartPower 冻结入口。
 *
 * <p>仅拦截最上游的 6 个总闸口：
 * <ul>
 *   <li>{@code GreezeManagerService.reportLoopOnce()}：保持 {@code milletEnable = false}，
 *       阻止激活 PowerKeeper / PowerStrategyMode / PerfService / PreloadStateManager /
 *       triggerLaunchMode；同时不影响 {@code registerMonitor} 与 {@code millet_monitor}
 *       上报事件及 Cirno 的直接 JNI {@code monitorNet}；
 *   <li>{@code freezeUids} / {@code freezePids} / {@code freezeAction} / {@code freezeFloatWins}：
 *       在进入父级 {@code uid_&lt;uid&gt;/cgroup.freeze}、内核 {@code freezeBinder}、
 *       {@code proxyBinderAction}、UID 级断网 {@code updateAurogonUidRule} 与
 *       {@code closeSocketForAurogon} 之前直接拒绝；由于 {@code mFrozenPids} 始终为空，
 *       小米侧各 {@code thaw*} 入口也会自检后直接返回；
 *   <li>{@code PowerFrozenManager.isEnable()}：规避其静态初始化按系统属性默认开启，
 *       一并短路 SmartPower 侧全部冻结/解冻与回调路径。
 * </ul>
 *
 * <p>与 {@code VivoFreezeDenyHook}、{@code HonorFreezeDenyHook} 一致，本 hook 为小米设备
 * 常驻行为，切换 Re-Kernel / nkBinder 时不卸载。
 */
public class XiaomiFreezeDenyHook extends MethodHook {
    static final String GREEZE_SERVICE = "com.miui.server.greeze.GreezeManagerService";
    static final String POWER_FROZEN_MANAGER = "com.miui.server.smartpower.PowerFrozenManager";

    public XiaomiFreezeDenyHook(ClassLoader classLoader) {
        super(classLoader);
    }

    @Override
    protected HookTarget[] getTargets() {
        if (!SystemChecker.isXiaomi(classLoader)) {
            return new HookTarget[0];
        }
        return targetsFor(GREEZE_SERVICE, POWER_FROZEN_MANAGER);
    }

    static HookTarget[] targetsFor(String greezeClass, String powerFrozenClass) {
        CakeHooker.Callback skipVoid = skipCallback(() -> null);
        CakeHooker.Callback skipFalse = skipCallback(() -> false);
        CakeHooker.Callback skipEmptyList = skipCallback(ArrayList::new);
        return new HookTarget[] {
                HookTarget.method(greezeClass, "reportLoopOnce",
                        new Object[0], skipVoid),
                HookTarget.method(greezeClass, "freezeUids",
                        new Object[]{int[].class, long.class, int.class, String.class, boolean.class},
                        skipEmptyList),
                HookTarget.method(greezeClass, "freezePids",
                        new Object[]{int[].class, long.class, int.class, String.class},
                        skipEmptyList),
                HookTarget.method(greezeClass, "freezeAction",
                        new Object[]{int.class, int.class, String.class, boolean.class},
                        skipFalse),
                HookTarget.method(greezeClass, "freezeFloatWins",
                        new Object[]{List.class, String.class}, skipVoid),
                HookTarget.method(powerFrozenClass, "isEnable",
                        new Object[0], skipFalse)
        };
    }

    private static CakeHooker.Callback skipCallback(Supplier<Object> resultSupplier) {
        return new CakeHooker.Callback() {
            @Override
            public void call(CakeHooker.BeforeHookCallback callback) {
                callback.returnAndSkip(resultSupplier.get());
            }
        };
    }

    @Override
    public boolean isIgnoreError() {
        return !SystemChecker.isXiaomi(classLoader);
    }
}
