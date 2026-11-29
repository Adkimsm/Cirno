package nep.timeline.cirno.hooks.android.audio;

import android.os.Build;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

import nep.timeline.cirno.framework.HookTarget;
import nep.timeline.cirno.framework.MethodHook;
import nep.timeline.cirno.log.Log;
import nep.timeline.cirno.reflect.CakeHooker;
import nep.timeline.cirno.reflect.CakeReflection;
import nep.timeline.cirno.services.FreezerService;
import nep.timeline.cirno.utils.SystemChecker;

public class SendMediaButtonHook extends MethodHook {
    private static final String TARGET_CLASS = "com.android.server.media.MediaSessionRecord$SessionCb";
    private static final List<String> TARGET_METHODS = List.of(
            "sendMediaButton", "play", "playFromMediaId", "playFromSearch",
            "playFromUri", "next", "previous", "seekTo");

    public SendMediaButtonHook(ClassLoader classLoader) {
        super(classLoader);
    }

    @Override
    protected HookTarget[] getTargets() {
        if (SystemChecker.isSamsung(classLoader) && Build.VERSION.SDK_INT >= 37) {
            String record = "com.android.server.media.MediaSessionRecord";
            String controller = record + "$ControllerStub";
            return new HookTarget[]{
                    HookTarget.resolve(controller + "#mediaControls", loader -> {
                        Class<?> type = CakeReflection.findClassIfExists(controller, loader);
                        List<Method> methods = new ArrayList<>();
                        if (type != null && CakeReflection.findFieldIfExists(type, "mRecord") != null) {
                            for (Method method : type.getDeclaredMethods()) {
                                if (TARGET_METHODS.contains(method.getName())) methods.add(method);
                            }
                        }
                        return methods;
                    }, method -> createHookCallback("mRecord")),
                    HookTarget.method(record, "sendMediaButton", new Object[]{String.class, int.class, int.class,
                            boolean.class, android.view.KeyEvent.class, int.class, android.os.ResultReceiver.class},
                            createHookCallback(null))};
        }
        Class<?> targetClass = CakeReflection.findClassIfExists(TARGET_CLASS, classLoader);
        if (targetClass == null) {
            Log.w("MediaSessionRecord$SessionCb 不存在");
            return new HookTarget[0];
        }

        String fieldName = null;
        for (Field field : targetClass.getDeclaredFields()) {
            if (field.getType().getName().equals("com.android.server.media.MediaSessionRecord")) {
                fieldName = field.getName();
                break;
            }
        }

        if (fieldName == null) {
            Log.w("无法监听媒体按键!");
            return new HookTarget[0];
        }

        final String ownerField = fieldName;
        return new HookTarget[] {
                HookTarget.resolve(TARGET_CLASS + "#mediaButton",
                        classLoader -> {
                            List<Method> methods = new ArrayList<>();
                            for (Method method : targetClass.getDeclaredMethods()) {
                                if (TARGET_METHODS.contains(method.getName())) {
                                    methods.add(method);
                                }
                            }
                            return methods;
                        },
                        executable -> createHookCallback(ownerField))
        };
    }

    private static CakeHooker.Callback createHookCallback(String fieldName) {
        return new CakeHooker.Callback() {
            @Override
            public void call(CakeHooker.BeforeHookCallback callback) {
                try {
                    Object record = callback.getThisObject();
                    if (fieldName != null) record = CakeReflection.getObjectField(record, fieldName);
                    if (record instanceof java.lang.ref.WeakReference<?> reference) record = reference.get();
                    if (record == null) {
                        return;
                    }

                    int uid = CakeReflection.getIntField(record, "mOwnerUid");
                    FreezerService.temporaryUnfreezeIfNeed(uid, "媒体按键", 3000);
                } catch (Exception e) {
                    Log.e("媒体按键处理失败", e);
                }
            }
        };
    }
}
