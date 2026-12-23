package io.github.adkimsm.cirno.hooks.android.window;

import android.os.IBinder;
import android.view.View;

import io.github.adkimsm.cirno.framework.HookTarget;
import io.github.adkimsm.cirno.framework.MethodHook;
import io.github.adkimsm.cirno.handlers.OverlayHandler;
import io.github.adkimsm.cirno.log.Log;
import io.github.adkimsm.cirno.reflect.CakeHooker;
import io.github.adkimsm.cirno.reflect.CakeReflection;
import io.github.adkimsm.cirno.threads.Handlers;
import io.github.adkimsm.cirno.utils.PKGUtils;

public class WindowViewVisibilityHook extends MethodHook {
    private static final int TYPE_APPLICATION_OVERLAY = 2038;
    public WindowViewVisibilityHook(ClassLoader classLoader) {
        super(classLoader);
    }

    @Override
    protected HookTarget[] getTargets() {
        return new HookTarget[] {
                HookTarget.method("com.android.server.wm.WindowState", "setViewVisibility", new Object[]{int.class}, new CakeHooker.Callback() {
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

                    String packageName = (String) CakeReflection.getObjectField(session, "mPackageName");
                    int uid = CakeReflection.getIntField(session, "mUid");
                    IBinder token = (IBinder) CakeReflection.callMethod(client, "asBinder");
                    if (packageName == null || packageName.isEmpty() || token == null) {
                        return;
                    }

                    boolean visible = (int) callback.getArgs()[0] == View.VISIBLE;
                    int userId = PKGUtils.getUserId(uid);
                    Handlers.overlay.post(() -> {
                        try {
                            OverlayHandler.onWindowAppVisibilityChanged(
                                    packageName, userId, token, visible);
                        } catch (Exception e) {
                            Log.e("WindowViewVisibilityHook 处理异常", e);
                        }
                    });
                } catch (Exception e) {
                    Log.e("WindowViewVisibilityHook 异常", e);
                }
            }
        })
        };
    }

}
