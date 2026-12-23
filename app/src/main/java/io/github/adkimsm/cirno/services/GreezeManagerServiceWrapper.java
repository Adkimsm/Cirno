package io.github.adkimsm.cirno.services;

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
}
