package nep.timeline.cirno.hooks.android.freeze;

import nep.timeline.cirno.GlobalVars;
import nep.timeline.cirno.configs.settings.GlobalSettings;
import nep.timeline.cirno.framework.MethodHook;
import nep.timeline.cirno.hooks.android.binder.HansKernelUnfreezeHook;
import nep.timeline.cirno.hooks.android.xiaomi.GreezeManagerServiceHook;
import nep.timeline.cirno.hooks.android.xiaomi.MilletMonitorHook;
import nep.timeline.cirno.hooks.android.xiaomi.XiaomiHooks;
import nep.timeline.cirno.hooks.android.vivo.VivoHooks;
import nep.timeline.cirno.log.Log;
import nep.timeline.cirno.rekernel.ReKernel;
import nep.timeline.cirno.services.NkBinderService;
import nep.timeline.cirno.services.StatusBinderHub;

public class FreezeHookManager {
    private final MethodHook greezeHook;
    private final MethodHook milletHook;
    private final XiaomiHooks xiaomiHooks;
    private final MethodHook hansHook;
    private final VivoHooks vivoHooks;

    public FreezeHookManager(ClassLoader classLoader) {
        greezeHook = new GreezeManagerServiceHook(classLoader);
        milletHook = new MilletMonitorHook(classLoader);
        xiaomiHooks = new XiaomiHooks(classLoader);
        hansHook = new HansKernelUnfreezeHook(classLoader);
        vivoHooks = new VivoHooks(classLoader);
    }

    public void start(ClassLoader classLoader) {
        greezeHook.install();
        milletHook.install();
        xiaomiHooks.install();
        hansHook.install();
        vivoHooks.install();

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
                startAuto(classLoader, onReKernelConnected);
            }
        }
    }

    private void startAuto(ClassLoader classLoader, Runnable onReKernelConnected) {
        ReKernel.startKernel(classLoader, onReKernelConnected, () -> {
            // 先保存 Kernel 失败原因，后续后端启动可能改写 lastError
            String kernelError = org.sakion.rekernel.ReKernel.lastError;
            ReKernel.startEbpf(classLoader, () -> {
                onReKernelConnected.run();
                logFallbackSuccess(kernelError, "Re-Kernel eBPF");
            }, () -> startAutoVendorFallback(classLoader, kernelError));
        });
    }

    private void startAutoVendorFallback(ClassLoader classLoader, String kernelError) {
        if (XiaomiHooks.isAvailable()) {
            StatusBinderHub.setSignal(StatusBinderHub.SIGNAL_HOOK_TYPE, "Millet");
            logFallbackSuccess(kernelError, "Millet");
        } else if (hansHook.isHooked()) {
            StatusBinderHub.setSignal(StatusBinderHub.SIGNAL_HOOK_TYPE, "Hans");
            logFallbackSuccess(kernelError, "Hans");
        } else if (vivoHooks.isAvailable()) {
            StatusBinderHub.setSignal(StatusBinderHub.SIGNAL_HOOK_TYPE, "Vivo");
            logFallbackSuccess(kernelError, "Vivo");
        } else if (NkBinderService.isAvailable()) {
            NkBinderService.start(classLoader);
            logFallbackSuccess(kernelError, "nkBinder");
        } else {
            // 所有后端都失败，保留原始 Kernel 失败警告
            Log.w("ReKernel Kernel连接失败" + (kernelError != null ? ": " + kernelError : ""));
        }
    }

    private static void logFallbackSuccess(String kernelError, String target) {
        if (kernelError != null && kernelError.contains("Legacy")) {
            Log.w("未找到rekernel的 Legacy netlink 协议，回退至 " + target);
        } else {
            Log.w("ReKernel Kernel连接失败" + (kernelError != null ? ": " + kernelError : "") + "，回退至 " + target);
        }
        Log.i("成功连接至 " + target);
    }
}
