package io.github.adkimsm.cirno.hooks.android.provider;

import android.content.pm.ProviderInfo;

import io.github.adkimsm.cirno.entity.AppRecord;
import io.github.adkimsm.cirno.framework.HookTarget;
import io.github.adkimsm.cirno.framework.MethodHook;
import io.github.adkimsm.cirno.log.Log;
import io.github.adkimsm.cirno.reflect.CakeHooker;
import io.github.adkimsm.cirno.reflect.CakeReflection;
import io.github.adkimsm.cirno.services.AppService;
import io.github.adkimsm.cirno.services.FreezerService;
import io.github.adkimsm.cirno.utils.ReflectUtils;

public class ContentProviderAcquireHook extends MethodHook {
    private static final long TEMP_UNFREEZE_INTERVAL_MS = 3000L;

    public ContentProviderAcquireHook(ClassLoader classLoader) {
        super(classLoader);
    }

    @Override
    protected HookTarget[] getTargets() {
        return new HookTarget[] {
                HookTarget.method("com.android.server.am.ContentProviderHelper", "checkAssociationAndPermissionLocked", ReflectUtils.findParameterTypesOrDefault(
                CakeReflection.findClassIfExists("com.android.server.am.ContentProviderHelper", classLoader),
                "checkAssociationAndPermissionLocked",
                "com.android.server.am.ProcessRecord",
                ProviderInfo.class,
                int.class,
                int.class,
                boolean.class,
                String.class,
                long.class), new CakeHooker.Callback() {
            @Override
            public void call(CakeHooker.AfterHookCallback callback) {
                if (callback.throwable != null)
                    return;

                try {
                    Object[] args = callback.getArgs();
                    if (!(args[1] instanceof ProviderInfo providerInfo)
                            || providerInfo.applicationInfo == null)
                        return;

                    int callingUid = (int) args[2];
                    int targetUid = providerInfo.applicationInfo.uid;
                    if (callingUid < 0 || targetUid < 0 || callingUid == targetUid)
                        return;

                    String authority = providerInfo.authority;
                    if (authority == null || authority.isEmpty())
                        authority = (String) args[5];

                    for (AppRecord appRecord : AppService.getByUid(targetUid)) {
                        if (appRecord == null || !appRecord.isFrozen())
                            continue;

                        FreezerService.temporaryUnfreezeIfNeed(
                                appRecord,
                                "ContentProvider(" + authority + ", from_uid=" + callingUid + ")",
                                TEMP_UNFREEZE_INTERVAL_MS);
                    }
                } catch (Throwable throwable) {
                    Log.e("ContentProvider 获取处理失败", throwable);
                }
            }
        })
        };
    }

}
