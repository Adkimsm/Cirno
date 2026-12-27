package io.github.adkimsm.cirno.hooks.android.oplus;

import io.github.adkimsm.cirno.framework.HookTarget;
import io.github.adkimsm.cirno.framework.MethodHook;
import io.github.adkimsm.cirno.reflect.CakeHooker;
import io.github.adkimsm.cirno.utils.SystemChecker;

/**
 * 从源头禁用 Oplus / ColorOS 原生 Hans 的冻结与伴随限制行为。
 *
 * <p>仅拦截 4 个跨代际通用闸口：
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
 *   <li>{@code OplusHansProcessFreeze.notifyMindfulGameSceneChange(boolean)}：新版 ColorOS
 *       独立进程冻结器入口，拦截后保持 {@code mInGameScene=false}，阻断其直接调用
 *       {@code setProcessFrozen} 与 {@code freezeBinder}。
 * </ul>
 *
 * <p>不拦截 {@code HansCGroup.forceUnfreezeAllAppsByCgroupV2}：ColorOS 13~16 中该方法仅向 UID 父组
 * {@code uid_X/cgroup.freeze} 写入 {@code 0}，不会解冻 Cirno 在 {@code pid_Y/cgroup.freeze} 或
 * {@code /frozen} 中冻结的进程，反而用于在软重启后清理 Hans 残留的 UID 级冻结；ColorOS 17 中绕过
 * {@code isReady()} 的调用仅发生在早期 {@code initCore()}。
 *
 * <p>与 {@code XiaomiFreezeDenyHook}、{@code VivoFreezeDenyHook}、{@code HonorFreezeDenyHook}
 * 一致，本 hook 为 Oplus 设备常驻行为，切换 Re-Kernel / nkBinder 时不卸载。
 */
public class OplusFreezeDenyHook extends MethodHook {
    static final String OPLUS_HANS_MANAGER = "com.android.server.am.OplusHansManager";
    static final String OPLUS_HANS_DB_CONFIG = "com.android.server.hans.OplusHansDBConfig";
    static final String OPLUS_HANS_PROCESS_FREEZE = "com.android.server.am.OplusHansProcessFreeze";

    public OplusFreezeDenyHook(ClassLoader classLoader) {
        super(classLoader);
    }

    @Override
    protected HookTarget[] getTargets() {
        if (!SystemChecker.isOplus(classLoader)) {
            return new HookTarget[0];
        }
        return targetsFor(OPLUS_HANS_MANAGER, OPLUS_HANS_DB_CONFIG, OPLUS_HANS_PROCESS_FREEZE);
    }

    static HookTarget[] targetsFor(String hansManagerClass, String hansDbConfigClass,
                                   String hansProcessFreezeClass) {
        CakeHooker.Callback skipFalse = skipCallback(false);
        CakeHooker.Callback skipVoid = skipCallback(null);
        return new HookTarget[] {
                HookTarget.method(hansManagerClass, "isReady",
                        new Object[0], skipFalse),
                HookTarget.method(hansManagerClass, "hansEnabled",
                        new Object[0], skipFalse),
                HookTarget.method(hansDbConfigClass, "isFastFreezerEnable",
                        new Object[0], skipFalse),
                HookTarget.method(hansProcessFreezeClass, "notifyMindfulGameSceneChange",
                        new Object[]{boolean.class}, skipVoid)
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
        return !SystemChecker.isOplus(classLoader);
    }
}
