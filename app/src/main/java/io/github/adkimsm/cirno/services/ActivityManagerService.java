package io.github.adkimsm.cirno.services;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.PackageInfo;
import android.os.Build;
import android.os.UserHandle;
import android.os.UserManager;
import android.util.SparseArray;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;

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

    public static List<String> getInstalledPackageKeys() {
        Context context = getContext();
        if (context == null)
            throw new IllegalStateException("system server context unavailable");
        UserManager userManager = context.getSystemService(UserManager.class);
        if (userManager == null)
            throw new IllegalStateException("user manager unavailable");
        List<?> users = enumerateUsers(userManager);
        if (users.isEmpty())
            throw new IllegalStateException("failed to enumerate users");
        LinkedHashSet<String> keys = new LinkedHashSet<>();
        for (Object item : users) {
            int userId = item instanceof UserHandle ? item.hashCode() : CakeReflection.getIntField(item, "id");
            if (userId < 0)
                throw new IllegalStateException("invalid user id");
            Context userContext = createUserContext(context, userId);
            List<ApplicationInfo> applications = userContext.getPackageManager().getInstalledApplications(0);
            if (applications == null)
                throw new IllegalStateException("installed application query failed for user " + userId);
            for (ApplicationInfo application : applications) {
                if (application != null && application.packageName != null && !application.packageName.isEmpty())
                    keys.add(application.packageName + "#" + userId);
            }
        }
        ArrayList<String> result = new ArrayList<>(keys);
        Collections.sort(result);
        return result;
    }

    private static List<?> enumerateUsers(UserManager userManager) {
        try {
            Object handles = CakeReflection.callMethod(userManager, "getUserHandles", false);
            if (handles instanceof List<?> list) return list;
        } catch (Throwable ignored) {
        }
        Object users = CakeReflection.callMethod(userManager, "getUsers");
        if (users instanceof List<?> list) return list;
        throw new IllegalStateException("failed to enumerate users");
    }

    public static ApplicationInfo getApplicationInfoForList(String packageName, int userId) {
        Context context = getContext();
        if (context == null)
            throw new IllegalStateException("system server context unavailable");
        try {
            Context userContext = createUserContext(context, userId);
            return userContext.getPackageManager().getApplicationInfo(packageName, 0);
        } catch (Throwable e) {
            if (isNameNotFound(e)) return null;
            throw new IllegalStateException("application metadata query failed: " + packageName + "#" + userId, e);
        }
    }

    public static PackageInfo getPackageInfoForSignature(String packageName, int userId) {
        Context context = getContext();
        if (context == null)
            throw new IllegalStateException("system server context unavailable");
        try {
            Context userContext = createUserContext(context, userId);
            return userContext.getPackageManager().getPackageInfo(packageName, PackageManager.GET_SIGNING_CERTIFICATES);
        } catch (Throwable e) {
            if (isNameNotFound(e)) return null;
            throw new IllegalStateException("package signature query failed: " + packageName + "#" + userId, e);
        }
    }

    private static Context createUserContext(Context context, int userId) {
        UserHandle handle = (UserHandle) CakeReflection.callStaticMethod(UserHandle.class, "of", userId);
        return (Context) CakeReflection.callMethod(context, "createContextAsUser",
                new Class<?>[]{UserHandle.class, int.class}, handle, 0);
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
