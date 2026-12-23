package io.github.adkimsm.cirno.services;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.os.Build;
import android.util.SparseArray;

import io.github.adkimsm.cirno.reflect.CakeReflection;
import lombok.Setter;
import io.github.adkimsm.cirno.log.Log;
import io.github.adkimsm.cirno.utils.SystemChecker;

public class ActivityManagerService {
    @Setter
    public static volatile Object instance;

    public static Object getInstance() {
        return instance;
    }

    public static void restoreInstance(Object obj) {
        instance = obj;
    }

    public static Context getContext() {
        Object service = instance;
        return service == null ? null : (Context) CakeReflection.getObjectField(service, "mContext");
    }

    public static ApplicationInfo getApplicationInfo(String packageName, int userId) {
        try {
            Context context = getContext();
            if (context == null)
                return null;
            PackageManager packageManager = context.getPackageManager();
            if (packageManager == null)
                return null;
            return (ApplicationInfo) CakeReflection.callMethod(packageManager, "getApplicationInfoAsUser", packageName, PackageManager.GET_META_DATA | PackageManager.GET_SIGNING_CERTIFICATES, userId);
        } catch (Throwable e) {
            if (isNameNotFound(e))
                return null;
            Log.w("ActivityManagerService getApplicationInfo package=" + packageName + " userId=" + userId, e);
        }
        return null;
    }

    private static boolean isNameNotFound(Throwable throwable) {
        while (throwable != null) {
            if (throwable instanceof PackageManager.NameNotFoundException)
                return true;
            throwable = throwable.getCause();
        }
        return false;
    }

    public static int getCurrentOrTargetUserId() {
        Object service = instance;
        if (service == null)
            return -1;
        Object controller = CakeReflection.getObjectField(service, "mUserController");
        boolean samsungAndroid17 = SystemChecker.isSamsung(controller.getClass().getClassLoader()) && Build.VERSION.SDK_INT >= 37;
        if (!samsungAndroid17
                || CakeReflection.findMethodExactIfExists(controller.getClass(), "getCurrentOrTargetUserId") != null)
            return (int) CakeReflection.callMethod(controller, "getCurrentOrTargetUserId");
        synchronized (CakeReflection.getObjectField(controller, "mLock")) {
            int target = CakeReflection.getIntField(controller, "mTargetUserId");
            return target >= 0 ? target : CakeReflection.getIntField(controller, "mCurrentUserId");
        }
    }

    public static String[] getPackagesForUid(int uid) {
        Context context = getContext();

        if (context == null)
            return null;

        PackageManager packageManager = context.getPackageManager();
        return packageManager.getPackagesForUid(uid);
    }

    public static Object getPidsSelfLocked() {
        Object service = instance;
        return service == null ? null : CakeReflection.getObjectField(service, "mPidsSelfLocked");
    }

    // Caller holds the framework PidMap lock for both size and valueAt.
    public static int getPidMapSizeLocked(Object pidMap) {
        boolean samsungAndroid17 = SystemChecker.isSamsung(pidMap.getClass().getClassLoader()) && Build.VERSION.SDK_INT >= 37;
        if (!samsungAndroid17
                || CakeReflection.findMethodExactIfExists(pidMap.getClass(), "size") != null)
            return (int) CakeReflection.callMethod(pidMap, "size");
        return ((SparseArray<?>) CakeReflection.getObjectField(pidMap, "mPidMap")).size();
    }
}
