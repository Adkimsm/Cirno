package io.github.adkimsm.cirno.hooks.android.window;

import android.os.IBinder;
import android.view.View;
import android.view.WindowManager;

import java.lang.reflect.Field;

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
        Class<?> windowStateClass = CakeReflection.findClassIfExists("com.android.server.wm.WindowState", classLoader);
        Class<?> sessionClass = CakeReflection.findClassIfExists("com.android.server.wm.Session", classLoader);
        Field attrsField = windowStateClass == null ? null : CakeReflection.findFieldIfExists(windowStateClass, "mAttrs");
        Field sessionField = windowStateClass == null ? null : CakeReflection.findFieldIfExists(windowStateClass, "mSession");
        Field clientField = windowStateClass == null ? null : CakeReflection.findFieldIfExists(windowStateClass, "mClient");
        Field typeField = CakeReflection.findFieldIfExists(WindowManager.LayoutParams.class, "type");
        Field packageNameField = sessionClass == null ? null : CakeReflection.findFieldIfExists(sessionClass, "mPackageName");
        Field uidField = sessionClass == null ? null : CakeReflection.findFieldIfExists(sessionClass, "mUid");
        return new HookTarget[] {
                HookTarget.method("com.android.server.wm.WindowState", "setViewVisibility", new Object[]{int.class}, CakeHooker.after(callback -> {
                    try {
                        Object windowState = callback.getThisObject();
                        Object attrs = attrsField != null
                                ? attrsField.get(windowState)
                                : CakeReflection.getObjectField(windowState, "mAttrs");
                        if (attrs == null) {
                            return;
                        }
                        int type = (typeField != null && attrs instanceof WindowManager.LayoutParams)
                                ? typeField.getInt(attrs)
                                : CakeReflection.getIntField(attrs, "type");
                        if (type != TYPE_APPLICATION_OVERLAY) {
                            return;
                        }

                        Object session = sessionField != null
                                ? sessionField.get(windowState)
                                : CakeReflection.getObjectField(windowState, "mSession");
                        Object client = clientField != null
                                ? clientField.get(windowState)
                                : CakeReflection.getObjectField(windowState, "mClient");
                        if (session == null || client == null) {
                            return;
                        }

                        String packageName = (String) (packageNameField != null
                                ? packageNameField.get(session)
                                : CakeReflection.getObjectField(session, "mPackageName"));
                        int uid = uidField != null
                                ? uidField.getInt(session)
                                : CakeReflection.getIntField(session, "mUid");
                        IBinder token = (IBinder) CakeReflection.callMethod(client, "asBinder");
                        if (packageName == null || packageName.isEmpty() || token == null) {
                            return;
                        }

                        boolean visible = (int) callback.getArg(0) == View.VISIBLE;
                        int userId = PKGUtils.getUserId(uid);
                        OverlayHandler.markPending(token);
                        OverlayHandler.post(() -> {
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
                }))
        };
    }

}
