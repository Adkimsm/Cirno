package io.github.adkimsm.cirno.hooks.android.notification;

import java.lang.reflect.Method;
import java.util.List;

import io.github.adkimsm.cirno.entity.AppRecord;
import io.github.adkimsm.cirno.framework.HookTarget;
import io.github.adkimsm.cirno.framework.MethodHook;
import io.github.adkimsm.cirno.log.Log;
import io.github.adkimsm.cirno.reflect.CakeHooker;
import io.github.adkimsm.cirno.reflect.CakeReflection;
import io.github.adkimsm.cirno.services.AppService;
import io.github.adkimsm.cirno.threads.FreezerHandler;
import io.github.adkimsm.cirno.threads.Handlers;

public class NotificationHook extends MethodHook {
    private static final String TARGET_CLASS = "com.android.server.notification.NotificationManagerService";
    private static final String TARGET_METHOD = "enqueueNotificationInternal";

    public NotificationHook(ClassLoader classLoader) {
        super(classLoader);
    }

    private CakeHooker.Callback targetCallback() {
        return new CakeHooker.Callback() {
            @Override
            public void call(CakeHooker.BeforeHookCallback callback) {
                int userId = (int) callback.getArgs()[7];
                String packageName = callback.getArgs()[0].toString();
                // Preserve ordering with a push already queued by BroadcastIntentHook.
                Handlers.broadcast.post(() -> {
                    AppRecord record = AppService.peek(packageName, userId);
                    if (record != null) FreezerHandler.notificationReceived(record);
                });
            }
        };
    }

    @Override
    protected HookTarget[] getTargets() {
        return new HookTarget[] {
                HookTarget.resolve(TARGET_CLASS + "#" + TARGET_METHOD,
                        classLoader -> {
                            Class<?> clazz = CakeReflection.findClassIfExists(TARGET_CLASS, classLoader);
                            if (clazz == null) {
                                Log.e("无法监听通知意图!");
                                return List.of();
                            }

                            Method targetMethod = null;
                            for (Method method : clazz.getDeclaredMethods()) {
                                if (method.getName().equals(TARGET_METHOD)
                                        && (targetMethod == null
                                        || targetMethod.getParameterTypes().length < method.getParameterTypes().length)) {
                                    targetMethod = method;
                                }
                            }

                            if (targetMethod == null) {
                                Log.e("无法监听通知意图!");
                                return List.of();
                            }
                            return List.of(targetMethod);
                        },
                        executable -> targetCallback())
        };
    }
}
