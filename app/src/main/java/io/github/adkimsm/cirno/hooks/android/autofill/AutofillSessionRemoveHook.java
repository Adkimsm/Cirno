package io.github.adkimsm.cirno.hooks.android.autofill;

import android.os.Build;

import io.github.adkimsm.cirno.entity.AppRecord;
import io.github.adkimsm.cirno.framework.HookTarget;
import io.github.adkimsm.cirno.framework.MethodHook;
import io.github.adkimsm.cirno.log.Log;
import io.github.adkimsm.cirno.reflect.CakeHooker;
import io.github.adkimsm.cirno.reflect.CakeReflection;
import io.github.adkimsm.cirno.threads.FreezerHandler;
import io.github.adkimsm.cirno.utils.AutofillData;
import io.github.adkimsm.cirno.utils.ReflectUtils;
import io.github.adkimsm.cirno.utils.SystemChecker;

public class AutofillSessionRemoveHook extends MethodHook {
    public AutofillSessionRemoveHook(ClassLoader classLoader) {
        super(classLoader);
    }

    @Override
    protected HookTarget[] getTargets() {
        boolean sessionMethod = SystemChecker.isSamsung(classLoader) && Build.VERSION.SDK_INT >= 37;
        String owner = sessionMethod ? "com.android.server.autofill.Session" : "com.android.server.autofill.AutofillManagerServiceImpl";
        String method = sessionMethod ? "removeFromServiceLocked" : "removeSessionLocked";
        Object[] params = sessionMethod ? new Object[0] : ReflectUtils.findParameterTypesOrDefault(
                CakeReflection.findClassIfExists(owner, classLoader), method, int.class);
        return new HookTarget[]{HookTarget.method(owner, method, params, new CakeHooker.Callback() {
            @Override
            public void call(CakeHooker.AfterHookCallback callback) {
                try {
                    if (callback.throwable != null) {
                        Log.w("Autofill removeSession 原方法异常", callback.throwable);
                        return;
                    }

                    Object receiver = callback.getThisObject();
                    int sessionId = sessionMethod ? CakeReflection.getIntField(receiver, "id") : (int) callback.getArgs()[0];
                    if (sessionMethod) {
                        Object manager = CakeReflection.getObjectField(receiver, "mService");
                        android.util.SparseArray<?> sessions = (android.util.SparseArray<?>) CakeReflection.getObjectField(manager, "mSessions");
                        if (sessions.get(sessionId) == receiver) return;
                    }
                    int userId = CakeReflection.getIntField(receiver, sessionMethod ? "userId" : "mUserId");

                    AppRecord appRecord = AutofillData.removeSession(userId, sessionId);
                    if (appRecord == null) {
                        return;
                    }

                    if (AutofillData.hasActiveSession(appRecord)) {
                        return;
                    }

                    if (appRecord.equals(AutofillData.currentAutofillApp)) {
                        AutofillData.currentAutofillApp = null;
                    }
                    FreezerHandler.sendFreezeMessage(appRecord, "自动填充结束");
                } catch (Throwable e) {
                    Log.e("AutofillSessionRemoveHook 处理失败", e);
                }
            }
        })
        };
    }

}
