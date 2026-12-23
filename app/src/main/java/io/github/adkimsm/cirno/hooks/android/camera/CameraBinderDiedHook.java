package io.github.adkimsm.cirno.hooks.android.camera;

import io.github.adkimsm.cirno.reflect.CakeHooker;
import io.github.adkimsm.cirno.framework.HookTarget;
import io.github.adkimsm.cirno.framework.MethodHook;
import io.github.adkimsm.cirno.handlers.CameraHandler;
import io.github.adkimsm.cirno.log.Log;
import io.github.adkimsm.cirno.threads.Handlers;

public class CameraBinderDiedHook extends MethodHook {
    public CameraBinderDiedHook(ClassLoader classLoader) {
        super(classLoader);
    }

    @Override
    protected HookTarget[] getTargets() {
        return new HookTarget[] {
                HookTarget.method("com.android.server.camera.CameraServiceProxy", "binderDied", new Object[]{}, new CakeHooker.Callback() {
            @Override
            public void call(CakeHooker.AfterHookCallback callback) {
                Handlers.camera.post(() -> {
                    try {
                        CameraHandler.clearAll();
                    } catch (Exception e) {
                        Log.e("CameraBinderDiedHook 处理异常", e);
                    }
                });
            }
        })
        };
    }

}
