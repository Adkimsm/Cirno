package io.github.adkimsm.cirno.hooks.android.camera;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;

import io.github.adkimsm.cirno.reflect.CakeHooker;
import io.github.adkimsm.cirno.reflect.CakeReflection;
import io.github.adkimsm.cirno.framework.HookTarget;
import io.github.adkimsm.cirno.framework.MethodHook;
import io.github.adkimsm.cirno.handlers.CameraHandler;
import io.github.adkimsm.cirno.log.Log;
import io.github.adkimsm.cirno.services.ActivityManagerService;
import io.github.adkimsm.cirno.threads.Handlers;
import io.github.adkimsm.cirno.utils.ReflectUtils;

public class CameraStateHook extends MethodHook {
    public CameraStateHook(ClassLoader classLoader) {
        super(classLoader);
    }

    @Override
    protected HookTarget[] getTargets() {
        return new HookTarget[] {
                HookTarget.method("com.android.server.camera.CameraServiceProxy", "updateActivityCount", ReflectUtils.findParameterTypesOrDefault(
                CakeReflection.findClassIfExists("com.android.server.camera.CameraServiceProxy", classLoader),
                "updateActivityCount", "android.hardware.CameraSessionStats"), new CakeHooker.Callback() {
            @Override
            public void call(CakeHooker.AfterHookCallback callback) {
                try {
                    if (callback.getArgs().length < 1) {
                        return;
                    }

                    Object cameraState = callback.getArgs()[0];
                    if (cameraState == null) {
                        return;
                    }

                    String cameraId = (String) CakeReflection.callMethod(cameraState, "getCameraId");
                    String clientName = (String) CakeReflection.callMethod(cameraState, "getClientName");
                    int state = (int) CakeReflection.callMethod(cameraState, "getNewCameraState");

                    if (state != CameraHandler.CAMERA_STATE_ACTIVE
                            && state != CameraHandler.CAMERA_STATE_IDLE
                            && state != CameraHandler.CAMERA_STATE_CLOSED) {
                        return;
                    }

                    Set<Integer> userIds = resolveEnabledCameraUsers(callback.getThisObject());
                    Handlers.camera.post(() -> {
                        try {
                            CameraHandler.call(clientName, userIds, cameraId, state);
                        } catch (Exception e) {
                            Log.e("CameraStateHook 处理异常", e);
                        }
                    });
                } catch (Exception e) {
                    Log.e("CameraStateHook 异常", e);
                }
            }

            @SuppressWarnings("unchecked")
            private Set<Integer> resolveEnabledCameraUsers(Object proxy) {
                try {
                    Object enabledUsers = CakeReflection.getObjectField(proxy, "mEnabledCameraUsers");
                    if (enabledUsers instanceof Set<?>) {
                        Set<Integer> userIds = new LinkedHashSet<>();
                        for (Object userId : (Set<?>) enabledUsers) {
                            if (userId instanceof Integer) {
                                userIds.add((Integer) userId);
                            }
                        }
                        if (!userIds.isEmpty()) {
                            return userIds;
                        }
                    }
                } catch (Exception ignored) {
                }

                return Collections.singleton(ActivityManagerService.getCurrentOrTargetUserId());
            }
        })
        };
    }

}
