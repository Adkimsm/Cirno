package io.github.adkimsm.cirno.hooks.android.notification;

import io.github.adkimsm.cirno.framework.HookTarget;
import io.github.adkimsm.cirno.framework.InstallPolicy;
import io.github.adkimsm.cirno.framework.MethodHook;
import io.github.adkimsm.cirno.handlers.NotificationExemptionHandler;
import io.github.adkimsm.cirno.reflect.CakeHooker;

public class NotificationCancellationHook extends MethodHook {
    public NotificationCancellationHook(ClassLoader classLoader) {
        super(classLoader);
    }

    @Override
    protected HookTarget[] getTargets() {
        String serviceClass = "com.android.server.notification.NotificationManagerService";
        String recordClass = "com.android.server.notification.NotificationRecord";
        CakeHooker.Callback callback = new CakeHooker.Callback() {
            @Override
            public void call(CakeHooker.AfterHookCallback callback) {
                Object[] args = callback.getArgs();
                if (Boolean.TRUE.equals(args[5])) { // wasPosted
                    NotificationExemptionHandler.onNotificationChanged(args[0]);
                }
            }
        };
        return new HookTarget[] {
                HookTarget.method(serviceClass, "cancelNotificationLocked",
                        new Object[] {recordClass, boolean.class, int.class, int.class, int.class,
                                boolean.class, String.class, long.class}, callback),
                HookTarget.method(serviceClass, "cancelNotificationLocked",
                        new Object[] {recordClass, boolean.class, int.class, int.class, int.class,
                                boolean.class, String.class}, callback)
        };
    }

    @Override
    protected InstallPolicy getInstallPolicy() {
        return InstallPolicy.FIRST_SUCCESS;
    }
}
