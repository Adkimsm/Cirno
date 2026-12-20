package nep.timeline.cirno.hooks.android.freeze;

import nep.timeline.cirno.GlobalVars;
import nep.timeline.cirno.configs.settings.GlobalSettings;
import nep.timeline.cirno.framework.MethodHook;
import nep.timeline.cirno.hooks.android.binder.HansKernelUnfreezeHook;
import nep.timeline.cirno.hooks.android.honor.HonorFreezeDenyHook;
import nep.timeline.cirno.hooks.android.xiaomi.GreezeManagerServiceHook;
import nep.timeline.cirno.hooks.android.xiaomi.MilletMonitorHook;
import nep.timeline.cirno.hooks.android.xiaomi.XiaomiHooks;
import nep.timeline.cirno.hooks.android.vivo.VivoHooks;
import nep.timeline.cirno.rekernel.ReKernel;
import nep.timeline.cirno.services.NkBinderService;
import nep.timeline.cirno.services.StatusBinderHub;

public class FreezeHookManager {
    private final MethodHook greezeHook;
    private final MethodHook milletHook;
    private final XiaomiHooks xiaomiHooks;
    private final MethodHook hansHook;
    private final VivoHooks vivoHooks;
    private final MethodHook honorFreezeDenyHook;

    public FreezeHookManager(ClassLoader classLoader) {
        greezeHook = new GreezeManagerServiceHook(classLoader);
        milletHook = new MilletMonitorHook(classLoader);
        xiaomiHooks = new XiaomiHooks(classLoader);
        hansHook = new HansKernelUnfreezeHook(classLoader);
        vivoHooks = new VivoHooks(classLoader);
        honorFreezeDenyHook = new HonorFreezeDenyHook(classLoader);
    }

    public void start(ClassLoader classLoader) {
        greezeHook.install();
        milletHook.install();
        xiaomiHooks.install();
        hansHook.install();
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
                }
            }
            case GlobalSettings.HOOK_TYPE_HANS -> {
                if (hansHook.isHooked()) {
                    StatusBinderHub.setSignal(StatusBinderHub.SIGNAL_HOOK_TYPE, "Hans");
                }
            }
            case GlobalSettings.HOOK_TYPE_VIVO -> {
                if (VivoHooks.isAvailable()) {
                    StatusBinderHub.setSignal(StatusBinderHub.SIGNAL_HOOK_TYPE, "Vivo");
                }
            }
            case GlobalSettings.HOOK_TYPE_REKERNEL -> {
                StatusBinderHub.setSignal(StatusBinderHub.SIGNAL_HOOK_TYPE, "Re-Kernel Kernel");
                ReKernel.startKernel(classLoader, onReKernelConnected);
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
                // Auto: Re-Kernel Kernel > Re-Kernel eBPF > Millet/Hans/Vivo > nkBinder
                ReKernel.startKernel(classLoader, onReKernelConnected, () -> ReKernel.startEbpf(classLoader, onReKernelConnected, () -> {
                    if (XiaomiHooks.isAvailable()) {
                        StatusBinderHub.setSignal(StatusBinderHub.SIGNAL_HOOK_TYPE, "Millet");
                    } else if (hansHook.isHooked()) {
                        StatusBinderHub.setSignal(StatusBinderHub.SIGNAL_HOOK_TYPE, "Hans");
                    } else if (VivoHooks.isAvailable()) {
                        StatusBinderHub.setSignal(StatusBinderHub.SIGNAL_HOOK_TYPE, "Vivo");
                    } else if (NkBinderService.isAvailable()) {
                        NkBinderService.start(classLoader);
                    }
                }));
            }
        }
    }
}
