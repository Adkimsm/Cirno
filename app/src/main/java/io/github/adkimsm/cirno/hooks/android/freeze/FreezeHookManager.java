package io.github.adkimsm.cirno.hooks.android.freeze;

import io.github.adkimsm.cirno.GlobalVars;
import io.github.adkimsm.cirno.configs.settings.GlobalSettings;
import io.github.adkimsm.cirno.framework.MethodHook;
import io.github.adkimsm.cirno.hooks.android.binder.HansKernelUnfreezeHook;
import io.github.adkimsm.cirno.hooks.android.honor.HonorFreezeDenyHook;
import io.github.adkimsm.cirno.hooks.android.oplus.OplusFreezeDenyHook;
import io.github.adkimsm.cirno.hooks.android.xiaomi.GreezeManagerServiceHook;
import io.github.adkimsm.cirno.hooks.android.xiaomi.MilletMonitorHook;
import io.github.adkimsm.cirno.hooks.android.xiaomi.XiaomiFreezeDenyHook;
import io.github.adkimsm.cirno.hooks.android.xiaomi.XiaomiHooks;
import io.github.adkimsm.cirno.hooks.android.vivo.VivoHooks;
import io.github.adkimsm.cirno.log.Log;
import io.github.adkimsm.cirno.rekernel.ReKernel;
import io.github.adkimsm.cirno.services.GreezeManagerServiceWrapper;
import io.github.adkimsm.cirno.services.NkBinderService;
import io.github.adkimsm.cirno.services.StatusBinderHub;

public class FreezeHookManager {
    private final MethodHook greezeHook;
    private final MethodHook milletHook;
    private final MethodHook xiaomiFreezeDenyHook;
    private final XiaomiHooks xiaomiHooks;
    private final MethodHook hansHook;
    private final MethodHook oplusFreezeDenyHook;
    private final VivoHooks vivoHooks;
    private final MethodHook honorFreezeDenyHook;

    public FreezeHookManager(ClassLoader classLoader) {
        greezeHook = new GreezeManagerServiceHook(classLoader);
        milletHook = new MilletMonitorHook(classLoader);
        xiaomiFreezeDenyHook = new XiaomiFreezeDenyHook(classLoader);
        xiaomiHooks = new XiaomiHooks(classLoader);
        hansHook = new HansKernelUnfreezeHook(classLoader);
        oplusFreezeDenyHook = new OplusFreezeDenyHook(classLoader);
        vivoHooks = new VivoHooks(classLoader);
        honorFreezeDenyHook = new HonorFreezeDenyHook(classLoader);
    }

    public void start(ClassLoader classLoader) {
        if (GreezeManagerServiceWrapper.getInstance() != null) {
            GreezeManagerServiceWrapper.releaseExistingFreezes(classLoader);
        }
        greezeHook.install();
        milletHook.install();
        xiaomiFreezeDenyHook.install();
        xiaomiHooks.install();
        hansHook.install();
        oplusFreezeDenyHook.install();
        vivoHooks.install();
        honorFreezeDenyHook.install();

        StatusBinderHub.setSignal("available_millet", XiaomiHooks.isAvailable() ? "1" : "0");
        StatusBinderHub.setSignal("available_hans", hansHook.isHooked() ? "1" : "0");
        StatusBinderHub.setSignal("available_vivo", VivoHooks.isAvailable() ? "1" : "0");
        StatusBinderHub.setSignal("available_nkbinder", NkBinderService.isAvailable() ? "1" : "0");

        String hookType = GlobalVars.globalSettings != null
                ? GlobalVars.globalSettings.hookType : GlobalSettings.HOOK_TYPE_AUTO;

        ReKernel.probeAvailableReKernel();

        Runnable onReKernelConnected = () -> {
            xiaomiHooks.unhookAll();
            hansHook.unhook();
            vivoHooks.unhookEventHooks();
        };

        switch (hookType) {
            case GlobalSettings.HOOK_TYPE_MILLET -> {
                if (XiaomiHooks.isAvailable()) {
                    StatusBinderHub.setSignal(StatusBinderHub.SIGNAL_HOOK_TYPE, "Millet");
                    Log.i("唤醒后端已启用: Millet");
                } else {
                    Log.w("唤醒后端 Millet 不可用");
                }
            }
            case GlobalSettings.HOOK_TYPE_HANS -> {
                if (hansHook.isHooked()) {
                    StatusBinderHub.setSignal(StatusBinderHub.SIGNAL_HOOK_TYPE, "Hans");
                    Log.i("唤醒后端已启用: Hans");
                } else {
                    Log.w("唤醒后端 Hans 不可用");
                }
            }
            case GlobalSettings.HOOK_TYPE_VIVO -> {
                if (VivoHooks.isAvailable()) {
                    StatusBinderHub.setSignal(StatusBinderHub.SIGNAL_HOOK_TYPE, "Vivo");
                    Log.i("唤醒后端已启用: Vivo");
                } else {
                    Log.w("唤醒后端 Vivo 不可用");
                }
            }
            case GlobalSettings.HOOK_TYPE_REKERNEL -> {
                StatusBinderHub.setSignal(StatusBinderHub.SIGNAL_HOOK_TYPE, "Re-Kernel Kernel");
                ReKernel.startKernel(classLoader, onReKernelConnected);
            }
            case GlobalSettings.HOOK_TYPE_REKERNEL_X -> {
                StatusBinderHub.setSignal(StatusBinderHub.SIGNAL_HOOK_TYPE, "ReKernel-X");
                ReKernel.startReKernelX(classLoader, onReKernelConnected);
            }
            case GlobalSettings.HOOK_TYPE_REKERNEL_EBPF -> {
                StatusBinderHub.setSignal(StatusBinderHub.SIGNAL_HOOK_TYPE, "Re-Kernel eBPF");
                ReKernel.startEbpf(classLoader, onReKernelConnected);
            }
            case GlobalSettings.HOOK_TYPE_NKBINDER -> {
                xiaomiHooks.unhookAll();
                hansHook.unhook();
                vivoHooks.unhookEventHooks();
                NkBinderService.start(classLoader);
            }
            default -> {
                // Auto: Re-Kernel Kernel > ReKernel-X > Re-Kernel eBPF > Millet/Hans/Vivo > nkBinder
                ReKernel.startKernel(classLoader, onReKernelConnected,
                        () -> ReKernel.startReKernelX(classLoader, onReKernelConnected,
                                () -> ReKernel.startEbpf(classLoader, onReKernelConnected, () -> {
                    if (XiaomiHooks.isAvailable()) {
                        StatusBinderHub.setSignal(StatusBinderHub.SIGNAL_HOOK_TYPE, "Millet");
                        Log.i("唤醒后端已启用: Millet");
                    } else if (hansHook.isHooked()) {
                        StatusBinderHub.setSignal(StatusBinderHub.SIGNAL_HOOK_TYPE, "Hans");
                        Log.i("唤醒后端已启用: Hans");
                    } else if (VivoHooks.isAvailable()) {
                        StatusBinderHub.setSignal(StatusBinderHub.SIGNAL_HOOK_TYPE, "Vivo");
                        Log.i("唤醒后端已启用: Vivo");
                    } else if (NkBinderService.isAvailable()) {
                        NkBinderService.start(classLoader);
                    } else {
                        Log.w("未检测到可用的内核或厂商唤醒后端");
                    }
                })));
            }
        }
    }
}
