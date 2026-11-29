package nep.timeline.cirno.services;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import nep.timeline.cirno.BuildConfig;
import nep.timeline.cirno.hooks.android.vivo.VivoHooks;
import nep.timeline.cirno.provide.StatusBinderFacade;
import nep.timeline.cirno.reflect.CakeHooker;
import nep.timeline.cirno.utils.SystemChecker;

public final class StatusBinderHub {
    public static final String SIGNAL_HOOK_TYPE = "hook_type";
    private static final Map<String, String> SIGNALS = new ConcurrentHashMap<>();
    private static final Set<String> missingHooks = ConcurrentHashMap.newKeySet();
    private static final Gson gson = new Gson();

    private StatusBinderHub() {
    }

    public static final StatusBinderFacade statusBinder = new StatusBinderFacade() {
        @Override
        public String getSignal(String key) {
            return StatusBinderHub.getSignal(key);
        }

        @Override
        public String getStatusSnapshot() {
            JsonObject obj = new JsonObject();
            obj.addProperty("error", StatusBinderHub.getSignal("error"));
            obj.addProperty("missing_hook_count", missingHooks.size());

            ClassLoader hostClassLoader = CakeHooker.getHostClassLoader();
            boolean isXiaomi = SystemChecker.isXiaomi(hostClassLoader);
            boolean isOplus = !isXiaomi && SystemChecker.isOplus(hostClassLoader);
            boolean isVivo = !isXiaomi && !isOplus && SystemChecker.isVivo(hostClassLoader);
            obj.addProperty("device_type", isXiaomi ? "xiaomi" : isOplus ? "oplus" : isVivo ? "vivo" : "other");

            obj.addProperty("hook_type", StatusBinderHub.getSignal("hook_type"));

            JsonArray hookTypes = new JsonArray();
            if ("1".equals(StatusBinderHub.getSignal("available_millet"))) hookTypes.add("Millet");
            if ("1".equals(StatusBinderHub.getSignal("available_hans"))) hookTypes.add("Hans");
            if ("1".equals(StatusBinderHub.getSignal("available_vivo"))) hookTypes.add("Vivo");
            String availableReKernel = StatusBinderHub.getSignal("available_rekernel");
            if (isAvailableReKernel(availableReKernel, "kernel") || "1".equals(availableReKernel)) {
                hookTypes.add("Re-Kernel Kernel");
            }
            if (isAvailableReKernel(availableReKernel, "ebpf") || "1".equals(availableReKernel)) {
                hookTypes.add("Re-Kernel eBPF");
            }
            if ("1".equals(StatusBinderHub.getSignal("available_nkbinder"))) hookTypes.add("nkBinder");
            obj.add("available_hook_types", hookTypes);

            obj.addProperty("hook_version", BuildConfig.VERSION_NAME);
            obj.addProperty("hook_fingerprint", BuildConfig.HOOK_FINGERPRINT);
            obj.addProperty("packet_available", isPacketAvailable());
            obj.addProperty("frozen_cgroup_failed", "1".equals(StatusBinderHub.getSignal("frozen_cgroup_failed")));
            obj.addProperty("frozen_init_failed", "1".equals(StatusBinderHub.getSignal("frozen_init_failed")));

            return gson.toJson(obj);
        }

        @Override
        public boolean isPacketAvailable() {
            if (nep.timeline.cirno.rekernel.ReKernel.isRunning()) {
                return true;
            }
            return SystemChecker.isOplus(CakeHooker.getHostClassLoader())
                    || GreezeManagerServiceWrapper.instance != null
                    || VivoHooks.isNetworkAvailable();
        }

        @Override
        public String getHookVersion() {
            return BuildConfig.VERSION_NAME;
        }
    };

    public static void signalError() {
        SIGNALS.put("error", "1");
    }

    public static void reportMissingHook(String name) {
        missingHooks.add(name);
    }

    public static boolean setSignal(String key, String value) {
        if (key == null || key.isEmpty()) {
            return false;
        }
        SIGNALS.put(key, value == null ? "" : value);
        return true;
    }

    public static String getSignal(String key) {
        if (key == null || key.isEmpty()) {
            return "";
        }
        String value = SIGNALS.get(key);
        return value == null ? "" : value;
    }

    private static boolean isAvailableReKernel(String value, String type) {
        if (value == null || value.isEmpty() || "0".equals(value)) {
            return false;
        }
        String[] parts = value.split(",");
        for (String part : parts) {
            if (type.equals(part.trim())) {
                return true;
            }
        }
        return false;
    }
}
