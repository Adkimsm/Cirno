package nep.timeline.cirno.hooks.android.audio;

import android.os.Build;
import android.os.SystemClock;
import android.view.KeyEvent;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

import nep.timeline.cirno.framework.HookTarget;
import nep.timeline.cirno.framework.MethodHook;
import nep.timeline.cirno.framework.XposedInstance;
import nep.timeline.cirno.log.Log;
import nep.timeline.cirno.reflect.CakeHooker;
import nep.timeline.cirno.reflect.CakeReflection;
import nep.timeline.cirno.services.BackgroundStartRuntime;
import nep.timeline.cirno.services.MediaControlRecovery;
import nep.timeline.cirno.services.MediaDispatchScope;
import nep.timeline.cirno.utils.SystemChecker;

public class SendMediaButtonHook extends MethodHook {
    private static final String RECORD = "com.android.server.media.MediaSessionRecord";
    private static final String SESSION_CB = RECORD + "$SessionCb";
    private static final String DISPATCH = "com.android.server.media.MediaSessionService$SessionManagerImpl";
    private static final String HOLDER = "com.android.server.media.MediaButtonReceiverHolder";
    private static final List<String> LEGACY_SAMSUNG_CONTROLS = List.of(
            "sendMediaButton", "play", "playFromMediaId", "playFromSearch",
            "playFromUri", "next", "previous", "seekTo");

    public SendMediaButtonHook(ClassLoader classLoader) {
        super(classLoader);
    }

    @Override
    protected HookTarget[] getTargets() {
        List<HookTarget> targets = new ArrayList<>();
        boolean samsung = SystemChecker.isSamsung(classLoader) && Build.VERSION.SDK_INT >= 37;
        if (samsung) {
            // Preserve the existing One UI control branch; this is not new hardware authorization.
            targets.add(controlTarget(RECORD + "$ControllerStub", "mRecord", true));
            targets.add(controlTarget(RECORD, null, false));
        } else {
            Class<?> type = CakeReflection.findClassIfExists(SESSION_CB, classLoader);
            String owner = null;
            if (type != null) {
                for (Field field : type.getDeclaredFields()) {
                    if (field.getType().getName().equals(RECORD)) {
                        if (owner != null) {
                            Log.w("媒体 SessionCb owner 不唯一，停用控制恢复");
                            owner = null;
                            break;
                        }
                        owner = field.getName();
                    }
                }
            }
            if (owner != null)
                targets.add(controlTarget(SESSION_CB, owner, false));
        }

        // New entry contracts are verified only against the fixed AOSP 12–16 sources.
        if (Build.VERSION.SDK_INT >= 31 && Build.VERSION.SDK_INT <= 36) {
            targets.add(HookTarget.resolve(DISPATCH + "#dispatchMediaKeyEventLocked",
                    loader -> resolveMethods(DISPATCH, loader, MediaHookSignatures::isDispatch),
                    method -> XposedInstance.deoptimize(method) ? dispatchCallback() : null));
            targets.add(HookTarget.resolve(HOLDER + "#send",
                    loader -> resolveMethods(HOLDER, loader, MediaHookSignatures::isHolderSend),
                    method -> XposedInstance.deoptimize(method) ? holderCallback() : null));
        } else {
            Log.w("媒体 dispatch/receiver 新入口 UNVERIFIED，保留既有控制恢复");
        }
        return targets.toArray(new HookTarget[0]);
    }

    private HookTarget controlTarget(String className, String ownerField, boolean controller) {
        return HookTarget.resolve(className + "#mediaControls", loader -> {
            Class<?> type = CakeReflection.findClassIfExists(className, loader);
            if (type == null || (ownerField != null
                    && CakeReflection.findFieldIfExists(type, ownerField) == null))
                return List.of();
            // Samsung's record entry is only the existing seven-argument media-button path.
            return resolveMethods(className, loader, method -> className.equals(RECORD)
                    ? MediaHookSignatures.isSessionButton(method)
                    // Preserve the pre-existing OEM method family, not a new signature claim.
                    : controller ? LEGACY_SAMSUNG_CONTROLS.contains(method.getName())
                            : MediaHookSignatures.isControl(method, false));
        }, method -> controlCallback(ownerField));
    }

    private static List<Method> resolveMethods(String name, ClassLoader loader,
            java.util.function.Predicate<Method> predicate) {
        Class<?> type = CakeReflection.findClassIfExists(name, loader);
        if (type == null)
            return List.of();
        List<Method> methods = new ArrayList<>();
        for (Method method : type.getDeclaredMethods()) {
            if (predicate.test(method))
                methods.add(method);
        }
        return methods;
    }

    private static CakeHooker.ReplacementCallback controlCallback(String ownerField) {
        return chain -> {
            MediaDispatchScope scope = null;
            try {
                scope = MediaDispatchScope.control();
                Object record = chain.getThisObject();
                if (ownerField != null)
                    record = CakeReflection.getObjectField(record, ownerField);
                if (record instanceof java.lang.ref.WeakReference<?> reference)
                    record = reference.get();
                if (scope.claimTarget(record)) {
                    MediaControlRecovery.request(
                            (String) CakeReflection.getObjectField(record, "mPackageName"),
                            CakeReflection.getIntField(record, "mUserId"),
                            CakeReflection.getIntField(record, "mOwnerUid"),
                            CakeReflection.getIntField(record, "mOwnerPid"));
                }
            } catch (Throwable error) {
                MediaControlRecovery.warn("媒体控制证据不可读，跳过本次恢复");
            }
            // Original exceptions propagate unchanged. Never retry proceed after an exception.
            try {
                return chain.proceed();
            } finally {
                if (scope != null)
                    scope.close();
            }
        };
    }

    private static CakeHooker.ReplacementCallback dispatchCallback() {
        return chain -> {
            MediaDispatchScope scope = null;
            try {
                List<Object> args = chain.getArgs();
                KeyEvent event = (KeyEvent) args.get(4);
                // Captured by framework before clearCallingIdentity and carried by its key handler.
                scope = MediaDispatchScope.dispatch(new MediaDispatchScope.Input(
                        (int) args.get(2), (int) args.get(1), event.getDownTime(),
                        event.getEventTime(), event.getAction(), event.getKeyCode(),
                        event.getRepeatCount(), event.getDeviceId(), BackgroundStartRuntime.currentEpoch()));
            } catch (Throwable error) {
                MediaControlRecovery.warn("媒体 dispatch 证据不可读，未建立来源关联");
            }
            try {
                return chain.proceed();
            } finally {
                if (scope != null)
                    scope.close();
            }
        };
    }

    private static CakeHooker.Callback holderCallback() {
        return new CakeHooker.Callback() {
            @Override
            public void call(CakeHooker.BeforeHookCallback callback) {
                MediaDispatchScope scope = MediaDispatchScope.current();
                // Observation only: neither holder metadata nor caller flags prove hardware input.
                if (scope == null || scope.input() == null) {
                    MediaControlRecovery.warn("媒体 receiver 未关联实际 dispatch，未覆盖");
                    return;
                }
                KeyEvent event = (KeyEvent) callback.getArgs()[1];
                if (event == null || !scope.input().matches(event.getDownTime(), event.getEventTime(),
                        event.getAction(), event.getKeyCode(), event.getRepeatCount(),
                        event.getDeviceId(), BackgroundStartRuntime.currentEpoch(), SystemClock.uptimeMillis())) {
                    MediaControlRecovery.warn("媒体 receiver 事件不匹配或过期，未覆盖");
                    return;
                }
                Object holder = callback.getThisObject();
                Object pendingIntent = CakeReflection.getObjectField(holder, "mPendingIntent");
                Object component = CakeReflection.getObjectField(holder, "mComponentName");
                int userId = CakeReflection.getIntField(holder, "mUserId");
                if (userId < 0) {
                    MediaControlRecovery.warn("媒体 receiver user 未解析，未覆盖");
                    return;
                }
                MediaControlRecovery.warn(pendingIntent != null
                        ? "媒体 receiver PI 已观察：最终目标核验及授权待阶段 6A"
                        : component != null
                                ? "媒体显式 receiver 已观察：投递贯通待阶段 6A"
                                : "媒体 receiver 无精确组件，未覆盖");
            }

            @Override
            public void call(CakeHooker.AfterHookCallback callback) {
                if (callback.throwable != null || Boolean.FALSE.equals(callback.result))
                    MediaControlRecovery.warn("媒体 receiver 原派发失败，未补发按键或回执");
            }
        };
    }
}
