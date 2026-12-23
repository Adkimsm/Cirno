package io.github.adkimsm.cirno.hooks.android.xiaomi;

import io.github.adkimsm.cirno.framework.MethodHook;

public class XiaomiHooks {
    private static XiaomiHooks instance;
    private final MethodHook binderTransHook;
    private final MethodHook reportNetHook;
    private final MethodHook reportSignalHook;

    public XiaomiHooks(ClassLoader classLoader) {
        instance = this;
        binderTransHook = new io.github.adkimsm.cirno.hooks.android.binder.MilletBinderTransHook(classLoader);
        reportNetHook = new ReportNetHook(classLoader);
        reportSignalHook = new ReportSignalHook(classLoader);
    }

    public void install() {
        binderTransHook.install();
        reportNetHook.install();
        reportSignalHook.install();
    }

    public static boolean isAvailable() {
        return instance != null && instance.binderTransHook.isHooked();
    }

    public void unhookAll() {
        binderTransHook.unhook();
        reportNetHook.unhook();
        reportSignalHook.unhook();
    }
}
