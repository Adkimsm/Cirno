package nep.timeline.cirno.hooks.android.autofill;

import android.os.Build;

import nep.timeline.cirno.entity.AppRecord;
import nep.timeline.cirno.framework.HookTarget;
import nep.timeline.cirno.framework.MethodHook;
import nep.timeline.cirno.log.Log;
import nep.timeline.cirno.reflect.CakeHooker;
import nep.timeline.cirno.reflect.CakeReflection;
import nep.timeline.cirno.threads.FreezerHandler;
import nep.timeline.cirno.utils.AutofillData;
import nep.timeline.cirno.utils.ReflectUtils;
import nep.timeline.cirno.utils.SystemChecker;

public class AutofillSessionRemoveHook extends MethodHook {
    public AutofillSessionRemoveHook(ClassLoader classLoader) {
        super(classLoader, "清理结束的自动填充会话");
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
                    Log.d("Autofill removeSession 命中 sessionId=" + sessionId + " userId=" + userId);

                    AppRecord appRecord = AutofillData.removeSession(userId, sessionId);
                    if (appRecord == null) {
                        Log.d("Autofill removeSession 未找到记录 sessionId=" + sessionId + " userId=" + userId);
                        return;
                    }

                    Log.i("Autofill session 结束 sessionId=" + sessionId
                            + " app=" + appRecord.getPackageNameWithUser() + " activeSessions=" + AutofillData.getSessionCount());

                    if (AutofillData.hasActiveSession(appRecord)) {
                        Log.d("Autofill provider 保持豁免 app=" + appRecord.getPackageNameWithUser()
                                + " activeSessions=" + AutofillData.getActiveSessionCount(appRecord));
                        return;
                    }

                    if (appRecord.equals(AutofillData.currentAutofillApp)) {
                        AutofillData.currentAutofillApp = null;
                    }
                    Log.d("Autofill provider 结束豁免 app=" + appRecord.getPackageNameWithUser());
                    Log.d("Autofill provider 发送冻结 app=" + appRecord.getPackageNameWithUser());
                    FreezerHandler.sendFreezeMessage(appRecord);
                } catch (Throwable e) {
                    Log.e("AutofillSessionRemoveHook 处理失败", e);
                }
            }
        })
        };
    }

}
