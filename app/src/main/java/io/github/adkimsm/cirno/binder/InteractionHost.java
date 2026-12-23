package io.github.adkimsm.cirno.binder;

import android.content.ComponentName;
import android.content.Context;
import android.content.pm.ActivityInfo;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;

/** Fixed host identities. Provider authorization is only a prefilter; it cannot attest a PID. */
enum InteractionHost {
    SYSTEM_UI("com.android.systemui", "com.android.systemui", null),
    LEGACY_CHOOSER("android", "android:ui", "com.android.internal.app.ChooserActivity"),
    LEGACY_RESOLVER("android", "system:ui", "com.android.internal.app.ResolverActivity"),
    PROFILE_FORWARDER("android", "system", "com.android.internal.app.IntentForwarderActivity"),
    MODULE_CHOOSER("com.android.intentresolver", "com.android.intentresolver",
            "com.android.intentresolver.ChooserActivity");

    static final String START_AS_CALLER = "android.permission.START_ACTIVITY_AS_CALLER";
    private static final int MATCH_INSTALL = PackageManager.MATCH_DIRECT_BOOT_AWARE
            | PackageManager.MATCH_DIRECT_BOOT_UNAWARE;

    final String packageName;
    final String processName;
    private final String activityClass;

    InteractionHost(String packageName, String processName, String activityClass) {
        this.packageName = packageName;
        this.processName = processName;
        this.activityClass = activityClass;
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
        // PMS synthesizes this framework ActivityInfo; it has no manifest activity entry.
        // The server still checks the exact ActivityRecord, app process and source token.
        if (this == LEGACY_RESOLVER) return app.uid == android.os.Process.SYSTEM_UID ? app : null;
        if (activityClass == null) return processName.equals(app.processName) ? app : null;
        ActivityInfo activity = pm.getActivityInfo(new ComponentName(packageName, activityClass), MATCH_INSTALL);
        if (!activity.enabled || !processName.equals(activity.processName)
                || !matchesApp(activity.applicationInfo) || activity.applicationInfo.uid != app.uid)
            return null;
        if (this == MODULE_CHOOSER && pm.checkPermission(START_AS_CALLER, packageName)
                != PackageManager.PERMISSION_GRANTED) return null;
        return app;
    }

    boolean matchesApp(ApplicationInfo app) {
        return app != null && packageName.equals(app.packageName) && app.enabled
                && (app.flags & (ApplicationInfo.FLAG_SYSTEM | ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0;
    }

    boolean matchesActivity(ActivityInfo info) {
        return activityClass != null && info != null && (activityClass.equals(info.name)
                || this == PROFILE_FORWARDER && ("com.android.internal.app.ForwardIntentToParent".equals(info.name)
                        || "com.android.internal.app.ForwardIntentToManagedProfile".equals(info.name))
                || this == MODULE_CHOOSER && "com.android.intentresolver.ResolverActivity".equals(info.name))
                && processName.equals(info.processName) && matchesApp(info.applicationInfo);
    }

    static InteractionHost fromProcess(String packageName, String processName) {
        for (var host : values())
            if (host.packageName.equals(packageName) && host.processName.equals(processName)) return host;
        return null;
    }
}
