package io.github.adkimsm.cirno.utils;

import android.content.pm.ApplicationInfo;
import android.os.Process;
import android.os.UserHandle;

public class PKGUtils {
    public static int getUserId(int uid) {
        return UserHandle.getUserHandleForUid(uid).hashCode();
    }

    public static boolean isSystemApp(ApplicationInfo applicationInfo) {
        if (applicationInfo == null)
            return true;

        return isSystemApp(applicationInfo.uid, applicationInfo.flags);
    }

    public static boolean isSystemApp(int uid, int flags) {
        return uid % 100_000 < Process.FIRST_APPLICATION_UID
                || (flags & (ApplicationInfo.FLAG_SYSTEM | ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0;
    }
}
