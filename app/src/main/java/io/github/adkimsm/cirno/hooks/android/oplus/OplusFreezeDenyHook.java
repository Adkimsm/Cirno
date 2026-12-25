package io.github.adkimsm.cirno.hooks.android.oplus;

import java.lang.reflect.Method;

import io.github.adkimsm.cirno.framework.HookTarget;
import io.github.adkimsm.cirno.framework.MethodHook;
import io.github.adkimsm.cirno.reflect.CakeHooker;
import io.github.adkimsm.cirno.utils.SystemChecker;

/**
 * 从源头禁用 Oplus / ColorOS 原生 Hans 的冻结、伴随限制与批量反向解冻行为。
 *
 * <p>仅拦截 5 个跨代际通用闸口：
 * <ul>
 *   <li>{@code OplusHansManager.isReady()}：返回 {@code false}，拦截上游 90 余个限制/广播代理/
 *       Binder 代理/场景入口以及 {@code HansAppStateMachine.enter()}；同时在 Cirno 的
 *       {@code HansKernelUnfreezeHook} 处理完内核事件后令 {@code unfreezeForKernel} 提前返回；
 *   <li>{@code OplusHansManager.hansEnabled()}：返回 {@code false}，在 {@code HansCGroup.sendHansSignal}
 *       冻结分支拦截绕过 {@code isReady()} 的路径（预加载冻结、OGuard、直接冻结），保证
 *       {@code OplusHansPackage.isFrozen()} 恒为 {@code false}；且不修改
 *       {@code HansConfig.hansEnabled()}，使 {@code updateHansPolicy -> hansDaemonEnable(true)}
 *       保持 {@code sys.hans.enable=true} 与 {@code HansLocalSocketServer -> unfreezeForKernel}
 *       内核事件通道存活；
 *   <li>{@code OplusHansDBConfig.isFastFreezerEnable()}：返回 {@code false}，一并阻断全部
 *       {@code enterFastFreezer} 与 {@code enterFastFreezeByHighload}（覆盖 {@code FastFreezeEnter}
 *       / {@code fastFreezeEnter}）；
 *   <li>{@code HansCGroup.forceUnfreezeAllAppsByCgroupV2(...)}：跳过 1/2/3 参重载，防止 RUS
 *       配置更新触发 {@code restartHansConfig} 或 {@code handleChangeGroup} 遍历 cgroup v2
 *       解冻 Cirno 已冻结的进程；
 *   <li>{@code OplusHansProcessFreeze.notifyMindfulGameSceneChange(boolean)}：新版 ColorOS
 *       独立进程冻结器入口，拦截后保持 {@code mInGameScene=false}，阻断其直接调用
 *       {@code setProcessFrozen} 与 {@code freezeBinder}。
 * </ul>
 *
 * <p>与 {@code XiaomiFreezeDenyHook}、{@code VivoFreezeDenyHook}、{@code HonorFreezeDenyHook}
 * 一致，本 hook 为 Oplus 设备常驻行为，切换 Re-Kernel / nkBinder 时不卸载。
 */
public class OplusFreezeDenyHook extends MethodHook {
    static final String OPLUS_HANS_MANAGER = "com.android.server.am.OplusHansManager";
    static final String OPLUS_HANS_DB_CONFIG = "com.android.server.hans.OplusHansDBConfig";
    static final String HANS_CGROUP = "com.android.server.hans.freeze.HansCGroup";
    static final String OPLUS_HANS_PROCESS_FREEZE = "com.android.server.am.OplusHansProcessFreeze";

    public OplusFreezeDenyHook(ClassLoader classLoader) {
        super(classLoader);
    }

    @Override
    protected HookTarget[] getTargets() {
        if (!SystemChecker.isOplus(classLoader)) {
            return new HookTarget[0];
        }
        return targetsFor(OPLUS_HANS_MANAGER, OPLUS_HANS_DB_CONFIG, HANS_CGROUP, OPLUS_HANS_PROCESS_FREEZE);
    }

    static HookTarget[] targetsFor(String hansManagerClass, String hansDbConfigClass,
                                   String hansCGroupClass, String hansProcessFreezeClass) {
        CakeHooker.Callback skipFalse = skipCallback(false);
        CakeHooker.Callback skipVoid = skipCallback(null);
        return new HookTarget[] {
                HookTarget.method(hansManagerClass, "isReady",
                        new Object[0], skipFalse),
                HookTarget.method(hansManagerClass, "hansEnabled",
                        new Object[0], skipFalse),
                HookTarget.method(hansDbConfigClass, "isFastFreezerEnable",
                        new Object[0], skipFalse),
                HookTarget.overloads(hansCGroupClass, "forceUnfreezeAllAppsByCgroupV2",
                        new Object[][] {
                                {String.class, boolean.class, boolean.class},
                                {String.class, boolean.class},
                                {String.class}
                        },
                        OplusFreezeDenyHook::isForceUnfreezeCgroupV2,
                        skipVoid),
                HookTarget.method(hansProcessFreezeClass, "notifyMindfulGameSceneChange",
                        new Object[]{boolean.class}, skipVoid)
        };
    }

    private static boolean isForceUnfreezeCgroupV2(Method method) {
        return "forceUnfreezeAllAppsByCgroupV2".equals(method.getName())
                && method.getReturnType() == void.class;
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
        return !SystemChecker.isOplus(classLoader);
    }
}
