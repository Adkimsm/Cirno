package io.github.adkimsm.cirno.binder;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;

/** Fixed host identities. Provider authorization is only a prefilter; it cannot attest a PID. */
enum InteractionHost {
    SYSTEM_UI("com.android.systemui", "com.android.systemui");

    private static final int MATCH_INSTALL = PackageManager.MATCH_DIRECT_BOOT_AWARE
            | PackageManager.MATCH_DIRECT_BOOT_UNAWARE;

    final String packageName;
    final String processName;

    InteractionHost(String packageName, String processName) {
        this.packageName = packageName;
        this.processName = processName;
    }

    static InteractionHost fromPackage(String packageName) {
        for (InteractionHost host : values()) {
            if (host.packageName.equals(packageName)) return host;
        }
        return null;
    }

    ApplicationInfo installedIdentity(Context context) throws PackageManager.NameNotFoundException {
        PackageManager pm = context.getPackageManager();
        ApplicationInfo app = pm.getApplicationInfo(packageName, MATCH_INSTALL);
        if (!matchesApp(app)) return null;
        return processName.equals(app.processName) ? app : null;
    }

    boolean matchesApp(ApplicationInfo app) {
        return app != null && packageName.equals(app.packageName) && app.enabled
                && (app.flags & (ApplicationInfo.FLAG_SYSTEM | ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0;
    }

    static InteractionHost fromProcess(String packageName, String processName) {
        for (var host : values())
            if (host.packageName.equals(packageName) && host.processName.equals(processName)) return host;
        return null;
    }
}
