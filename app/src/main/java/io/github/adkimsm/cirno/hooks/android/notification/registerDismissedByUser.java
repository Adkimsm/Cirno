package io.github.adkimsm.cirno.hooks.android.notification;

import io.github.adkimsm.cirno.framework.HookTarget;
import io.github.adkimsm.cirno.framework.MethodHook;
import io.github.adkimsm.cirno.handlers.NotificationExemptionHandler;
import io.github.adkimsm.cirno.reflect.CakeHooker;

public class registerDismissedByUser extends MethodHook {
    public registerDismissedByUser(ClassLoader classLoader) {
        super(classLoader);
    }

    @Override
    protected HookTarget[] getTargets() {
        return new HookTarget[] {
                HookTarget.method("com.android.server.notification.NotificationUsageStats", "registerDismissedByUser",
                        new Object[] {"com.android.server.notification.NotificationRecord"}, new CakeHooker.Callback() {
                            @Override
                            public void call(CakeHooker.AfterHookCallback callback) {
                                NotificationExemptionHandler.onNotificationChanged(callback.getArgs()[0]);
                            }
                        })
        };
    }
}
