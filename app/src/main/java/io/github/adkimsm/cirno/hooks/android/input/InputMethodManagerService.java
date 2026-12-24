package io.github.adkimsm.cirno.hooks.android.input;

import android.os.Build;
import android.view.inputmethod.InputMethodInfo;

import java.util.Map;

import io.github.adkimsm.cirno.entity.AppRecord;
import io.github.adkimsm.cirno.framework.HookTarget;
import io.github.adkimsm.cirno.framework.MethodHook;
import io.github.adkimsm.cirno.log.Log;
import io.github.adkimsm.cirno.reflect.CakeHooker;
import io.github.adkimsm.cirno.reflect.CakeReflection;
import io.github.adkimsm.cirno.services.ActivityManagerService;
import io.github.adkimsm.cirno.services.AppService;
import io.github.adkimsm.cirno.services.FreezerService;
import io.github.adkimsm.cirno.threads.FreezerHandler;
import io.github.adkimsm.cirno.utils.InputMethodData;
import io.github.adkimsm.cirno.utils.ReflectUtils;
import io.github.adkimsm.cirno.utils.SystemChecker;

public class InputMethodManagerService extends MethodHook {
    private static final long OLD_IME_FREEZE_DELAY_MS = 3000L;

    public InputMethodManagerService(ClassLoader classLoader) {
        super(classLoader);
    }

    @Override
    protected HookTarget[] getTargets() {
        Object[] params = targetParams();
        if (params == null)
            return new HookTarget[0];
        return new HookTarget[] {
                HookTarget.methodWithFallback(targetClass(), targetMethod(), params,
                        SystemChecker.isSamsung(classLoader) && Build.VERSION.SDK_INT >= 37
                                ? new Object[]{int.class, int.class, int.class, String.class} : null, targetCallback())
        };
    }

    private String targetClass() {
        return "com.android.server.inputmethod.InputMethodManagerService";
    }

    private String targetMethod() {
        return "setInputMethodLocked";
    }

    private Object[] targetParams() {
        if (Build.VERSION.SDK_INT > Build.VERSION_CODES.VANILLA_ICE_CREAM)
            return ReflectUtils.findParameterTypesOrDefault(
                CakeReflection.findClassIfExists(targetClass(), classLoader),
                targetMethod(), String.class, int.class, int.class, int.class);
        return ReflectUtils.findParameterTypesOrDefault(
            CakeReflection.findClassIfExists(targetClass(), classLoader),
            targetMethod(), String.class, int.class);
    }

    private CakeHooker.Callback targetCallback() {
        return new CakeHooker.Callback() {
            @Override
            public void call(CakeHooker.BeforeHookCallback callback) {
                try {
                    if (callback.getArgs().length < 1) {
                        return;
                    }

                    Object[] args = callback.getArgs();
                    boolean idLast = args[0] instanceof Integer;
                    if (!(args[idLast ? 3 : 0] instanceof String id)) {
                        return;
                    }

                    if (id.isEmpty()) {
                        return;
                    }

                    int userId = (Build.VERSION.SDK_INT > Build.VERSION_CODES.VANILLA_ICE_CREAM
                            && args.length > 3)
                            ? (int) args[idLast ? 2 : 3]
                            : ActivityManagerService.getCurrentOrTargetUserId();

                    Object settings = resolveSettings(callback.getThisObject(), userId);

                    // 注意：thaw/sendFreezeMessage 必须在 InputMethodData 锁之外调用，
                    // 否则与 Freezer 线程（FreezerService 锁 -> InputMethodData 锁）构成 ABBA 死锁
                    AppRecord oldApp = null;
                    AppRecord appRecord = null;
                    boolean switched = false;

                    synchronized (InputMethodData.class) {
                        ensureMethodMap(callback.getThisObject(), settings);

                        Map<String, InputMethodInfo> inputMethodMap = InputMethodData.inputMethods;
                        if (inputMethodMap == null || inputMethodMap.isEmpty()) {
                            return;
                        }

                        InputMethodInfo inputMethodInfo = inputMethodMap.get(id);
                        if (inputMethodInfo == null) {
                            return;
                        }

                        if (inputMethodInfo.equals(InputMethodData.currentInputMethodInfo)) {
                            return;
                        }

                        oldApp = InputMethodData.currentInputMethodApp;
                        appRecord = AppService.get(inputMethodInfo.getPackageName(), userId);
                        InputMethodData.setCurrentInputMethodApp(appRecord, inputMethodInfo, userId);
                        switched = appRecord != oldApp;
                    }

                    if (!switched) {
                        return;
                    }

                    if (appRecord != null) {
                        FreezerService.thaw(appRecord, "当前输入法");
                    }
                    if (oldApp != null && !InputMethodData.isCurrentInputMethod(oldApp)) {
                        FreezerHandler.sendTemporaryFreezeMessage(oldApp, OLD_IME_FREEZE_DELAY_MS, "输入法切出");
                    }
                } catch (Throwable e) {
                    Log.e("InputMethodManagerService 处理失败", e);
                }
            }
        };
    }

    private Object resolveSettings(Object imms, int userId) {
        if (Build.VERSION.SDK_INT > Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            Class<?> repository = CakeReflection.findClassIfExists(
                    "com.android.server.inputmethod.InputMethodSettingsRepository", classLoader);
            if (repository != null) {
                try {
                    return CakeReflection.callStaticMethod(repository, "get", userId);
                } catch (Throwable ignored) {
                }
            }
        }
        try {
            return CakeReflection.getObjectField(imms, "mSettings");
        } catch (Throwable ignored) {
            return null;
        }
    }

    /**
     * 从 mSettings / InputMethodSettingsRepository 解析 mMethodMap（及 InputMethodMap.mMap）。
     * map 为空时每次重试，避免首次 settings 未就绪后永久失败。
     */
    @SuppressWarnings("unchecked")
    private void ensureMethodMap(Object imms, Object settings) {
        if (InputMethodData.instance == null) {
            InputMethodData.instance = imms;
        }

        if (InputMethodData.inputMethods != null && !InputMethodData.inputMethods.isEmpty()) {
            return;
        }

        if (settings == null) {
            InputMethodData.inputMethods = null;
            return;
        }

        try {
            Object map = CakeReflection.getObjectField(settings, "mMethodMap");
            if (map == null) {
                InputMethodData.inputMethods = null;
                return;
            }

            if ("com.android.server.inputmethod.InputMethodMap".equals(map.getClass().getTypeName())) {
                Object inner = CakeReflection.getObjectField(map, "mMap");
                InputMethodData.inputMethods = inner instanceof Map
                        ? (Map<String, InputMethodInfo>) inner
                        : null;
            } else if (map instanceof Map) {
                InputMethodData.inputMethods = (Map<String, InputMethodInfo>) map;
            } else {
                InputMethodData.inputMethods = null;
            }
        } catch (Throwable throwable) {
            Log.w("解析 InputMethod method map 失败", throwable);
            InputMethodData.inputMethods = null;
        }
    }
}
