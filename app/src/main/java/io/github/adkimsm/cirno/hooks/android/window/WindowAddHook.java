package io.github.adkimsm.cirno.hooks.android.window;

import android.os.IBinder;

import io.github.adkimsm.cirno.reflect.CakeHooker;
import io.github.adkimsm.cirno.reflect.CakeReflection;
import io.github.adkimsm.cirno.framework.HookTarget;
import io.github.adkimsm.cirno.framework.MethodHook;
import io.github.adkimsm.cirno.handlers.OverlayHandler;
import io.github.adkimsm.cirno.log.Log;
import io.github.adkimsm.cirno.threads.Handlers;
import io.github.adkimsm.cirno.utils.PKGUtils;
import io.github.adkimsm.cirno.utils.ReflectUtils;

public class WindowAddHook extends MethodHook {
    private static final int TYPE_APPLICATION_OVERLAY = 2038;

    public WindowAddHook(ClassLoader classLoader) {
        super(classLoader);
    }

    @Override
    protected HookTarget[] getTargets() {
        Object[] params = targetParams();
        if (params == null)
            return new HookTarget[0];
        return new HookTarget[] {
                HookTarget.method(targetClass(), targetMethod(), params, targetCallback())
        };
    }

    private String targetClass() {
        return "com.android.server.wm.WindowManagerService";
    }

    private String targetMethod() {
        return "addWindow";
    }

    private Object[] targetParams() {
        // 提供前 6 个核心参数，让工具匹配完整签名
        return ReflectUtils.findParameterTypesOrDefault(
            CakeReflection.findClassIfExists(targetClass(), classLoader),
            targetMethod(),
            "com.android.server.wm.Session",
            "android.view.IWindow",
            "android.view.WindowManager$LayoutParams",
            int.class,
            int.class,
            int.class
        );
    }

    private CakeHooker.Callback targetCallback() {
        return new CakeHooker.Callback() {
            @Override
            public void call(CakeHooker.AfterHookCallback callback) {
                try {
                    // WMS returns ADD_OKAY (0) combined with positive state flags such as
                    // ADD_FLAG_IN_TOUCH_MODE and ADD_FLAG_APP_VISIBLE. Only negative values are
                    // addWindow errors.
                    if (callback.throwable != null || !(callback.result instanceof Integer)
                            || (int) callback.result < 0) {
                        if (OverlayHandler.hasPendingOrTrackedTokens() && callback.getArgCount() >= 2) {
                            Object failedClient = callback.getArg(1);
                            if (failedClient != null) {
                                IBinder failedToken = (IBinder) CakeReflection.callMethod(failedClient, "asBinder");
                                if (OverlayHandler.isTrackedOrPending(failedToken)) {
                                    OverlayHandler.onWindowAddFailed(failedToken);
                                }
                            }
                        }
                        return;
                    }

                    if (callback.getArgs().length < 4) {
                        return;
                    }

                    // Session session = args[0]
                    Object session = callback.getArgs()[0];
                    if (session == null) {
                        return;
                    }

                    // IWindow client = args[1]
                    Object client = callback.getArgs()[1];
                    if (client == null) {
                        return;
                    }

                    // LayoutParams attrs = args[2]
                    Object attrs = callback.getArgs()[2];
                    if (attrs == null) {
                        return;
                    }

                    // 提取窗口类型
                    int windowType = (int) CakeReflection.getObjectField(attrs, "type");
                    if (windowType != TYPE_APPLICATION_OVERLAY) {
                        return;
                    }

                    // 提取包名
                    String packageName = (String) CakeReflection.getObjectField(attrs, "packageName");
                    if (packageName == null || packageName.isEmpty()) {
                        return;
                    }

                    // 提取 UID 和 userId
                    int uid = (int) CakeReflection.getObjectField(session, "mUid");
                    int userId = PKGUtils.getUserId(uid);

                    // 提取 client token
                    IBinder clientToken = (IBinder) CakeReflection.callMethod(client, "asBinder");
                    if (clientToken == null) {
                        return;
                    }

                    // 投递到 overlay 线程处理
                    OverlayHandler.markPending(clientToken);
                    OverlayHandler.post(() -> {
                        try {
                            // addWindow() only creates the WindowState. The window is not actually
                            // visible until setViewVisibility(View.VISIBLE) is observed.
                            OverlayHandler.onWindowAdded(packageName, userId, clientToken);
                        } catch (Exception e) {
                            Log.e("WindowAddHook 处理异常", e);
                        }
                    });

                } catch (Exception e) {
                    Log.e("WindowAddHook 异常", e);
                }
            }
        };
    }
}
