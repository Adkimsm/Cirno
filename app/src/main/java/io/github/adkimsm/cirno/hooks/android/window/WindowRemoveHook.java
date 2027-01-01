package io.github.adkimsm.cirno.hooks.android.window;

import android.os.Build;
import android.os.IBinder;

import io.github.adkimsm.cirno.reflect.CakeHooker;
import io.github.adkimsm.cirno.reflect.CakeReflection;
import io.github.adkimsm.cirno.framework.HookTarget;
import io.github.adkimsm.cirno.framework.InstallPolicy;
import io.github.adkimsm.cirno.framework.MethodHook;
import io.github.adkimsm.cirno.handlers.OverlayHandler;
import io.github.adkimsm.cirno.log.Log;
import io.github.adkimsm.cirno.threads.Handlers;
import io.github.adkimsm.cirno.utils.PKGUtils;
import io.github.adkimsm.cirno.utils.SystemChecker;

/**
 * Hook for monitoring overlay window removal.
 *
 * Android 14 releases use either removeWindow(Session, IWindow) or
 * removeClientToken(Session, IBinder). Resolve the available method instead of
 * choosing by SDK level.
 */
public class WindowRemoveHook extends MethodHook {

    public WindowRemoveHook(ClassLoader classLoader) {
        super(classLoader);
    }

    @Override
    protected HookTarget[] getTargets() {
        if (SystemChecker.isSamsung(classLoader) && Build.VERSION.SDK_INT >= 37) {
            return new HookTarget[]{HookTarget.method("com.android.server.wm.Session", "remove",
                    new Object[]{IBinder.class}, targetCallback(true))};
        }
        String serviceClass = "com.android.server.wm.WindowManagerService";
        CakeHooker.Callback callback = targetCallback(false);
        return new HookTarget[] {
                HookTarget.method(serviceClass, "removeClientToken",
                        new Object[]{"com.android.server.wm.Session", IBinder.class}, callback),
                HookTarget.method(serviceClass, "removeWindow",
                        new Object[]{"com.android.server.wm.Session", "android.view.IWindow"}, callback)
        };
    }

    @Override
    protected InstallPolicy getInstallPolicy() {
        return InstallPolicy.FIRST_SUCCESS;
    }

    private CakeHooker.Callback targetCallback(boolean sessionMethod) {
        return new CakeHooker.Callback() {
            @Override
            public void call(CakeHooker.BeforeHookCallback callback) {
                try {
                    Object session = sessionMethod ? callback.getThisObject() : callback.getArgs()[0];
                    if (session == null) {
                        return;
                    }

                    Object client = callback.getArgs()[sessionMethod ? 0 : 1];
                    if (client == null) {
                        return;
                    }
                    IBinder clientToken = client instanceof IBinder ? (IBinder) client
                            : (IBinder) CakeReflection.callMethod(client, "asBinder");
                    
                    if (clientToken == null || !OverlayHandler.isTrackedOrPending(clientToken)) {
                        return;
                    }

                    // 提取包名和 userId
                    int uid = (int) CakeReflection.getObjectField(session, "mUid");
                    int userId = PKGUtils.getUserId(uid);
                    String packageName = (String) CakeReflection.getObjectField(session, "mPackageName");

                    if (packageName == null || packageName.isEmpty()) {
                        return;
                    }

                    // 投递到 overlay 线程处理
                    OverlayHandler.post(() -> {
                        try {
                            OverlayHandler.onWindowRemoved(packageName, userId, clientToken);
                        } catch (Exception e) {
                            Log.e("WindowRemoveHook 处理异常", e);
                        }
                    });

                } catch (Exception e) {
                    Log.e("WindowRemoveHook 异常", e);
                }
            }
        };
    }
}
