package io.github.adkimsm.cirno.hooks.android.activity;

import android.content.pm.ApplicationInfo;
import android.os.IInterface;
import android.os.Process;

import io.github.adkimsm.cirno.reflect.CakeReflection;
import io.github.adkimsm.cirno.services.BackgroundStartPolicy.CallerState;
import io.github.adkimsm.cirno.services.ProcessIdentityAdapter;

final class ComponentCaller {
    private ComponentCaller() {}

    static CallerState fromWindowProcess(Object windowProcess, int uid, int pid, Object thread, Object source) {
        if (windowProcess == null || pid <= 0 || ProcessIdentityAdapter.pid(windowProcess) != pid
                || CakeReflection.getIntField(windowProcess, "mUid") != uid) return CallerState.UNKNOWN;
        ApplicationInfo app = (ApplicationInfo) CakeReflection.getObjectField(windowProcess, "mInfo");
        if (app == null || app.uid != uid || !ordinary(uid, app.packageName)) return CallerState.UNKNOWN;
        Object actualThread = ProcessIdentityAdapter.thread(windowProcess);
        if (!(actualThread instanceof IInterface current) || !current.asBinder().isBinderAlive()) return CallerState.UNKNOWN;
        if (thread != null && (!(thread instanceof IInterface expected) || current.asBinder() != expected.asBinder()))
            return CallerState.UNKNOWN;
        if (ProcessIdentityAdapter.hasVisibleActivities(windowProcess)) return CallerState.FOREGROUND;
        if (source != null && CakeReflection.getObjectField(source, "app") == windowProcess
                && !CakeReflection.getBooleanField(source, "finishing")
                && (boolean) CakeReflection.callMethod(source, "isVisible")) return CallerState.FOREGROUND;
        return CallerState.BACKGROUND;
    }

    static boolean ordinary(int uid, String packageName) {
        if (uid < 0 || packageName == null || packageName.isEmpty()) return false;
        int appId = uid % 100_000;
        return appId >= Process.FIRST_APPLICATION_UID && appId <= Process.LAST_APPLICATION_UID
                && !packageName.equals("android") && !packageName.equals("com.android.systemui")
                && !packageName.equals("com.android.intentresolver");
    }
}
