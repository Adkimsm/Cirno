package io.github.adkimsm.cirno.hooks.android.window;

import android.os.IBinder;

import io.github.adkimsm.cirno.framework.HookTarget;
import io.github.adkimsm.cirno.framework.MethodHook;
import io.github.adkimsm.cirno.handlers.OverlayHandler;
import io.github.adkimsm.cirno.log.Log;
import io.github.adkimsm.cirno.reflect.CakeHooker;
import io.github.adkimsm.cirno.reflect.CakeReflection;
import io.github.adkimsm.cirno.threads.Handlers;
import io.github.adkimsm.cirno.utils.PKGUtils;

public class WindowAppOpStateInitHook extends MethodHook {
    private static final int TYPE_APPLICATION_OVERLAY = 2038;

    public WindowAppOpStateInitHook(ClassLoader classLoader) {
        super(classLoader);
    }

    @Override
    protected HookTarget[] getTargets() {
        return new HookTarget[] {
                HookTarget.method("com.android.server.wm.WindowState", "initAppOpsState", new Object[0], new CakeHooker.Callback() {
            @Override
            public void call(CakeHooker.AfterHookCallback callback) {
                try {
                    Object windowState = callback.getThisObject();
                    Object attrs = CakeReflection.getObjectField(windowState, "mAttrs");
                    if ((int) CakeReflection.getObjectField(attrs, "type")
                            != TYPE_APPLICATION_OVERLAY) {
                        return;
                    }

                    Object session = CakeReflection.getObjectField(windowState, "mSession");
                    Object client = CakeReflection.getObjectField(windowState, "mClient");
                    if (session == null || client == null) {
                        return;
                    }

                    String packageName = (String) CakeReflection.getObjectField(session,
                            "mPackageName");
                    int uid = CakeReflection.getIntField(session, "mUid");
                    IBinder token = (IBinder) CakeReflection.callMethod(client, "asBinder");
                    if (packageName == null || packageName.isEmpty() || token == null) {
                        return;
                    }

                    boolean visible = CakeReflection.getBooleanField(windowState, "mAppOpVisibility");
                    int userId = PKGUtils.getUserId(uid);
                    OverlayHandler.markPending(token);
                    OverlayHandler.post(() -> {
                        try {
                            OverlayHandler.onWindowAppOpVisibilityChanged(
                                    packageName, userId, token, visible);
                        } catch (Exception e) {
                            Log.e("WindowAppOpStateInitHook 处理异常", e);
                        }
                    });
                } catch (Exception e) {
                    Log.e("WindowAppOpStateInitHook 异常", e);
                }
            }
        })
        };
    }

}
