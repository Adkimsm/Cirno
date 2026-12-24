package io.github.adkimsm.cirno.hooks.android.credentials;

import android.content.pm.ServiceInfo;

import io.github.adkimsm.cirno.configs.checkers.AppConfigs;
import io.github.adkimsm.cirno.entity.AppRecord;
import io.github.adkimsm.cirno.framework.HookTarget;
import io.github.adkimsm.cirno.framework.MethodHook;
import io.github.adkimsm.cirno.log.Log;
import io.github.adkimsm.cirno.reflect.CakeHooker;
import io.github.adkimsm.cirno.reflect.CakeReflection;
import io.github.adkimsm.cirno.services.AppService;
import io.github.adkimsm.cirno.services.FreezerService;
import io.github.adkimsm.cirno.utils.CredentialData;
import io.github.adkimsm.cirno.utils.PKGUtils;
import io.github.adkimsm.cirno.utils.ReflectUtils;

public class CredentialManagerServiceImplHook extends MethodHook {

    public CredentialManagerServiceImplHook(ClassLoader classLoader) {
        super(classLoader);
    }

    @Override
    public int getMinVersion() {
        return 34; // UPSIDE_DOWN_CAKE
    }

    @Override
    protected HookTarget[] getTargets() {
        return new HookTarget[] {
                HookTarget.method("com.android.server.credentials.CredentialManagerServiceImpl", "initiateProviderSessionForRequestLocked", ReflectUtils.findParameterTypesOrDefault(
                CakeReflection.findClassIfExists("com.android.server.credentials.CredentialManagerServiceImpl", classLoader),
                "initiateProviderSessionForRequestLocked",
                "com.android.server.credentials.RequestSession",
                java.util.List.class), new CakeHooker.Callback() {
            @Override
            public void call(CakeHooker.AfterHookCallback callback) {
                try {
                    if (callback.throwable != null) {
                        Log.w("Credential initiateProviderSession 原方法异常", callback.throwable);
                        return;
                    }

                    Object providerSession = callback.result;
                    if (providerSession == null) {
                        Log.d("Credential initiateProviderSession 忽略，返回值为null");
                        return;
                    }

                    Object infoObject = CakeReflection.getObjectField(callback.getThisObject(), "mInfo");
                    if (infoObject == null) {
                        Log.w("Credential provider 解析失败: mInfo is null");
                        return;
                    }

                    Object serviceInfoObject = CakeReflection.callMethod(infoObject, "getServiceInfo");
                    if (!(serviceInfoObject instanceof ServiceInfo serviceInfo)) {
                        Log.w("Credential provider 解析失败: getServiceInfo returned " + serviceInfoObject);
                        return;
                    }

                    if (serviceInfo == null || serviceInfo.packageName == null || serviceInfo.packageName.isEmpty()) {
                        Log.w("Credential provider 解析失败: packageName empty");
                        return;
                    }

                    int userId = CakeReflection.getIntField(callback.getThisObject(), "mUserId");
                    AppRecord appRecord = AppService.get(serviceInfo.packageName, userId);
                    if (appRecord == null) {
                        Log.d("Credential provider 未找到 AppRecord pkg=" + serviceInfo.packageName + " userId=" + userId);
                        return;
                    }

                    if (shouldSkipSystemProvider(appRecord)) {
                        return;
                    }

                    boolean newSession = CredentialData.putSession(userId, providerSession, appRecord);
                    Log.d("Credential provider session " + (newSession ? "开始" : "更新")
                            + " app=" + appRecord.getPackageNameWithUser()
                            + " activeSessions=" + CredentialData.getSessionCount());

                    FreezerService.thaw(appRecord);
                    Log.d("Credential provider 解冻 app=" + appRecord.getPackageNameWithUser());
                } catch (Throwable e) {
                    Log.e("CredentialManagerServiceImpl 处理失败", e);
                }
            }
        })
        };
    }

    static boolean shouldSkipSystemProvider(AppRecord appRecord) {
        return !appRecord.isFrozen()
                && PKGUtils.isSystemApp(appRecord.getApplicationInfo())
                && !AppConfigs.isBlackApp(appRecord.getPackageName(), appRecord.getUserId());
    }

}
