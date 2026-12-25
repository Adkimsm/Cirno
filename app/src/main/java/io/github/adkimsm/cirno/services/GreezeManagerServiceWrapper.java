package io.github.adkimsm.cirno.services;

import android.os.Binder;
import android.os.Build;

import io.github.adkimsm.cirno.log.Log;
import io.github.adkimsm.cirno.reflect.CakeReflection;

public class GreezeManagerServiceWrapper {
    public static volatile Object instance;

    public static void setInstance(Object obj) {
        instance = obj;
    }

    public static Object getInstance() {
        return instance;
    }

    public static void restoreInstance(Object obj) {
        instance = obj;
    }

    public static void monitorNet(int uid) {
        if (instance == null)
            return;
        if (Build.VERSION.SDK_INT < 34) {
            try {
                CakeReflection.callMethod(instance, "nAddConcernedUid", uid);
            } catch (Throwable throwable) {
                Log.e("monitorNet", throwable);
            }
        } else if (Build.VERSION.SDK_INT == 34) {
            try {
                CakeReflection.callMethod(instance, "nAddConcernedUid", uid);
            } catch (Throwable ignored) {
            }
            try {
                ClassLoader cl = instance.getClass().getClassLoader();
                Class<?> nativeClass = CakeReflection.findClass(
                        "com.miui.server.greeze.GreezeManagerServiceNative", cl);
                CakeReflection.callStaticMethod(nativeClass, "nAddConcernedUid", uid);
            } catch (Throwable ignored) {
            }
        } else {
            try {
                ClassLoader cl = instance.getClass().getClassLoader();
                Class<?> nativeClass = CakeReflection.findClass(
                        "com.miui.server.greeze.GreezeManagerServiceNative", cl);
                CakeReflection.callStaticMethod(nativeClass, "nAddConcernedUid", uid);
            } catch (Throwable throwable) {
                Log.e("monitorNet", throwable);
            }
        }
    }

    public static void clearMonitorNet(int uid) {
        if (instance == null)
            return;
        try {
            CakeReflection.callMethod(instance, "clearMonitorNet", uid);
        } catch (Throwable throwable) {
            Log.e("clearMonitorNet", throwable);
        }
    }

    /**
     * 热重载时在安装 {@code XiaomiFreezeDenyHook} 之前释放小米侧既有冻结、Binder 冻结/代理
     * 与 UID 断网规则，避免从旧版本升级时残留异常状态。
     */
    public static void releaseExistingFreezes(ClassLoader classLoader) {
        Object greeze = instance;
        if (greeze == null)
            return;
        ClassLoader cl = classLoader != null ? classLoader : greeze.getClass().getClassLoader();
        long token = Binder.clearCallingIdentity();
        try {
            try {
                CakeReflection.callMethod(greeze, "thawAll", "Cirno");
            } catch (Throwable t) {
                Log.w("释放 Greeze 既有冻结状态失败", t);
            }
            disableMilletFlag(cl);
            releasePowerFrozenManager(cl);
        } finally {
            Binder.restoreCallingIdentity(token);
        }
    }

    private static void disableMilletFlag(ClassLoader cl) {
        try {
            Class<?> debugConfig = CakeReflection.findClassIfExists(
                    "com.miui.server.greeze.GreezeManagerDebugConfig", cl);
            if (debugConfig != null) {
                CakeReflection.setStaticBooleanField(debugConfig, "milletEnable", false);
                return;
            }
        } catch (Throwable ignored) {
        }
        try {
            Class<?> greezeClass = CakeReflection.findClassIfExists(
                    "com.miui.server.greeze.GreezeManagerService", cl);
            if (greezeClass != null) {
                CakeReflection.setStaticBooleanField(greezeClass, "milletEnable", false);
            }
        } catch (Throwable ignored) {
        }
    }

    private static void releasePowerFrozenManager(ClassLoader cl) {
        try {
            Class<?> pfmClass = CakeReflection.findClassIfExists(
                    "com.miui.server.smartpower.PowerFrozenManager", cl);
            if (pfmClass != null) {
                try {
                    Object pfm = CakeReflection.callStaticMethod(pfmClass, "getInstance");
                    if (pfm != null) {
                        CakeReflection.callMethod(pfm, "thawAll", "Cirno");
                        CakeReflection.callMethod(pfm, "serviceReady", false);
                    }
                } catch (Throwable ignored) {
                }
                try {
                    CakeReflection.setStaticBooleanField(pfmClass, "sEnable", false);
                } catch (Throwable ignored) {
                }
            }
        } catch (Throwable ignored) {
        }
        try {
            Class<?> localServices = CakeReflection.findClassIfExists(
                    "com.android.server.LocalServices", cl);
            Class<?> smartPowerInternal = CakeReflection.findClassIfExists(
                    "com.miui.app.smartpower.SmartPowerServiceInternal", cl);
            if (localServices != null && smartPowerInternal != null) {
                Object service = CakeReflection.callStaticMethod(localServices, "getService", smartPowerInternal);
                if (service != null) {
                    CakeReflection.callMethod(service, "powerFrozenServiceReady", false);
                }
            }
        } catch (Throwable ignored) {
        }
    }
}
