package io.github.adkimsm.cirno.hooks.android.credentials;

import android.os.Build;

import java.util.Collection;

import io.github.adkimsm.cirno.entity.AppRecord;
import io.github.adkimsm.cirno.framework.HookTarget;
import io.github.adkimsm.cirno.framework.MethodHook;
import io.github.adkimsm.cirno.log.Log;
import io.github.adkimsm.cirno.reflect.CakeHooker;
import io.github.adkimsm.cirno.reflect.CakeReflection;
import io.github.adkimsm.cirno.threads.FreezerHandler;
import io.github.adkimsm.cirno.utils.CredentialData;
import io.github.adkimsm.cirno.utils.ReflectUtils;
import io.github.adkimsm.cirno.utils.SystemChecker;

public class CredentialRequestSessionFinishHook extends MethodHook {

    public CredentialRequestSessionFinishHook(ClassLoader classLoader) {
        super(classLoader);
    }

    @Override
    public int getMinVersion() {
        return 34; // UPSIDE_DOWN_CAKE
    }

    @Override
    protected HookTarget[] getTargets() {
        return new HookTarget[] {
                HookTarget.method("com.android.server.credentials.RequestSession", "finishSession",
                        SystemChecker.isSamsung(classLoader) && Build.VERSION.SDK_INT >= 37
                                ? new Object[]{int.class, boolean.class} : ReflectUtils.findParameterTypesOrDefault(
                CakeReflection.findClassIfExists("com.android.server.credentials.RequestSession", classLoader),
                "finishSession",
                boolean.class), new CakeHooker.Callback() {
            @Override
            @SuppressWarnings("unchecked")
            public void call(CakeHooker.BeforeHookCallback callback) {
                try {
                    Object thisObj = callback.getThisObject();
                    if (thisObj == null) {
                        return;
                    }

                    int userId = CakeReflection.getIntField(thisObj, "mUserId");
                    Object providersObj = CakeReflection.getObjectField(thisObj, "mProviders");
                    if (!(providersObj instanceof java.util.Map<?, ?> providers)) {
                        return;
                    }

                    Collection<?> sessions = providers.values();
                    for (Object providerSession : sessions) {
                        AppRecord appRecord = CredentialData.removeSession(userId, providerSession);
                        if (appRecord == null) {
                            continue;
                        }

                        if (!CredentialData.hasActiveSession(appRecord)) {
                            Log.d("Credential provider 发送冻结 app=" + appRecord.getPackageNameWithUser());
                            FreezerHandler.sendFreezeMessage(appRecord);
                        }
                    }
                } catch (Throwable e) {
                    Log.e("CredentialRequestSessionFinishHook 处理失败", e);
                }
            }
        })
        };
    }

}
