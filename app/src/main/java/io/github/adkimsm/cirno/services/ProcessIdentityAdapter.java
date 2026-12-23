package io.github.adkimsm.cirno.services;

import android.os.IInterface;

import java.lang.reflect.Method;

import io.github.adkimsm.cirno.reflect.CakeReflection;

/** Reads the current framework process; existing getters remain authoritative. */
public final class ProcessIdentityAdapter {
    private ProcessIdentityAdapter() {}

    private static Method getter(Class<?> owner, String name) {
        for (Class<?> type = owner; type != null; type = type.getSuperclass()) {
            Method method = CakeReflection.findMethodExactIfExists(type, name);
            if (method != null) return method;
        }
        return null;
    }

    private static Object read(Object owner, String name, String field, Class<?> expected) {
        Method method = getter(owner.getClass(), name);
        if (method != null) {
            if (!expected.isAssignableFrom(method.getReturnType()))
                throw new IllegalStateException("Unsupported process getter: " + method);
            return CakeReflection.callMethod(owner, name);
        }
        var member = CakeReflection.findField(owner.getClass(), field);
        if (!expected.isAssignableFrom(member.getType()))
            throw new IllegalStateException("Unsupported process field: " + member);
        return CakeReflection.getObjectField(owner, field);
    }

    public static Object thread(Object process) {
        // ApplicationThreadDeferred.asBinder() forwards to the actual mBase Binder.
        return read(process, "getThread", "mThread", IInterface.class);
    }

    public static long startSeq(Object process) {
        return (long) read(process, "getStartSeq", "mStartSeq", long.class);
    }

    public static int pid(Object process) {
        return (int) read(process, "getPid", "mPid", int.class);
    }

    public static Object windowProcess(Object process) {
        return read(process, "getWindowProcessController", "mWindowProcessController",
                CakeReflection.findClass("com.android.server.wm.WindowProcessController", process.getClass().getClassLoader()));
    }

    public static boolean hasVisibleActivities(Object process) {
        Method method = getter(process.getClass(), "hasVisibleActivities");
        if (method != null) {
            if (method.getReturnType() != boolean.class) throw new IllegalStateException("Unsupported process visibility getter");
            return (boolean) CakeReflection.callMethod(process, "hasVisibleActivities");
        }
        if (CakeReflection.findField(process.getClass(), "mActivityStateFlags").getType() != int.class)
            throw new IllegalStateException("Unsupported process visibility field");
        // AOSP visible-activity bit, verified in computeProcessActivityState and dump.
        int visible = CakeReflection.findFieldIfExists(process.getClass(), "ACTIVITY_STATE_FLAG_HAS_VISIBLE_ACTIVITIES") == null
                ? 0x10000 : CakeReflection.getStaticIntField(process.getClass(), "ACTIVITY_STATE_FLAG_HAS_VISIBLE_ACTIVITIES");
        return (CakeReflection.getIntField(process, "mActivityStateFlags") & visible) != 0;
    }
}
