package io.github.adkimsm.cirno.hooks.android.xiaomi;

import java.util.List;

import io.github.adkimsm.cirno.configs.checkers.AppConfigs;
import io.github.adkimsm.cirno.entity.AppRecord;
import io.github.adkimsm.cirno.framework.HookTarget;
import io.github.adkimsm.cirno.framework.MethodHook;
import io.github.adkimsm.cirno.hooks.android.freeze.FreezeBackend;
import io.github.adkimsm.cirno.reflect.CakeHooker;
import io.github.adkimsm.cirno.reflect.CakeReflection;
import io.github.adkimsm.cirno.utils.ReflectUtils;
import io.github.adkimsm.cirno.services.AppService;
import io.github.adkimsm.cirno.services.FreezerService;
import io.github.adkimsm.cirno.utils.SystemChecker;

public class ReportNetHook extends MethodHook {
    private static final long TEMP_UNFREEZE_INTERVAL_MS = 3000L;

    public ReportNetHook(ClassLoader classLoader) {
        super(classLoader);
    }

    @Override
    protected HookTarget[] getTargets() {
        return new HookTarget[] {
                HookTarget.method("com.miui.server.greeze.GreezeManagerService", "reportNet", ReflectUtils.findParameterTypesOrDefault(
                CakeReflection.findClassIfExists("com.miui.server.greeze.GreezeManagerService", classLoader),
                "reportNet",
                int.class,
                long.class), new CakeHooker.Callback() {
            @Override
            public void call(CakeHooker.BeforeHookCallback callback) {
                if (!FreezeBackend.shouldHandleMilletEvents())
                    return;

                int uid = (int) callback.getArgs()[0];

                List<AppRecord> appRecords = AppService.getByUid(uid);
                if (appRecords.isEmpty()) {
                    callback.returnAndSkip(null);
                    return;
                }

                boolean allowed = false;
                for (AppRecord appRecord : appRecords) {
                    if (appRecord == null)
                        continue;
                    if (!AppConfigs.isNetworkMessageAllowed(appRecord.getPackageName(), appRecord.getUserId()))
                        continue;
                    allowed = true;
                    FreezerService.temporaryUnfreezeIfNeed(appRecord, "Millet 网络", TEMP_UNFREEZE_INTERVAL_MS);
                }

                if (!allowed)
                    callback.returnAndSkip(null);
            }
        })
        };
    }

    @Override
    public boolean isIgnoreError() {
        return !SystemChecker.isXiaomi(classLoader);
    }
}
