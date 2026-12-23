package io.github.adkimsm.cirno.hooks.android.activity;

import android.app.usage.UsageEvents;
import android.os.Build;
import android.os.IBinder;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import io.github.adkimsm.cirno.reflect.CakeHooker;
import io.github.adkimsm.cirno.entity.AppRecord;
import io.github.adkimsm.cirno.framework.HookTarget;
import io.github.adkimsm.cirno.framework.MethodHook;
import io.github.adkimsm.cirno.log.Log;
import io.github.adkimsm.cirno.services.FreezerService;
import io.github.adkimsm.cirno.services.BackgroundStartProtection;
import io.github.adkimsm.cirno.services.OomAdjService;
import io.github.adkimsm.cirno.threads.FreezerHandler;
import io.github.adkimsm.cirno.utils.SystemChecker;
import io.github.adkimsm.cirno.virtuals.ActivityRecord;

public class ActivityStatsHook extends MethodHook {
    private final Map<IBinder, ActivityRecord> activityRecords = new ConcurrentHashMap<>();
    private final List<Integer> events = List.of(UsageEvents.Event.ACTIVITY_RESUMED, UsageEvents.Event.ACTIVITY_PAUSED, UsageEvents.Event.ACTIVITY_STOPPED, UsageEvents.Event.ACTIVITY_STOPPED + 1);

    public ActivityStatsHook(ClassLoader classLoader) {
        super(classLoader);
    }

    @Override
    protected HookTarget[] getTargets() {
        return new HookTarget[] {
                HookTarget.methodWithFallback("com.android.server.wm.ActivityTaskManagerService", "updateActivityUsageStats",
                        new Object[]{"com.android.server.wm.ActivityRecord", int.class},
                        SystemChecker.isSamsung(classLoader) && Build.VERSION.SDK_INT >= 37
                                ? new Object[]{int.class, "com.android.server.wm.ActivityRecord"} : null, new CakeHooker.Callback() {
            @Override
            public void call(CakeHooker.BeforeHookCallback callback) {
                Object[] args = callback.getArgs();
                boolean eventFirst = args[0] instanceof Integer;
                int event = (int) args[eventFirst ? 0 : 1];

                if (!events.contains(event))
                    return;

                Object activityObject = args[eventFirst ? 1 : 0];
                if (activityObject == null)
                    return;

                ActivityRecord record = new ActivityRecord(activityObject);

                ActivityRecord activityRecord = (event == UsageEvents.Event.ACTIVITY_RESUMED || event == UsageEvents.Event.ACTIVITY_PAUSED) ? activityRecords.computeIfAbsent(record.getToken(), k -> record) : activityRecords.remove(record.getToken());

                if (activityRecord == null)
                    return;

                AppRecord appRecord = activityRecord.toAppRecord();

                if (appRecord == null)
                    return;

                boolean changed = event == UsageEvents.Event.ACTIVITY_RESUMED || event == UsageEvents.Event.ACTIVITY_PAUSED
                        ? appRecord.getAppState().addActivity(activityRecord.getToken())
                        : appRecord.getAppState().removeActivity(activityRecord.getToken());

                if (appRecord.getAppState().isVisible())
                    BackgroundStartProtection.onActivityVisible(appRecord, appRecord.getAppState());

                if (!changed)
                    return;

                if (appRecord.getAppState().isVisible()) {
                    Log.d(appRecord.getPackageNameWithUser() + " 进入前台");
                    FreezerHandler.cancelNotificationWait(appRecord.getAppState());
                    FreezerService.thaw(appRecord);
                } else {
                    Log.d(appRecord.getPackageNameWithUser() + " 进入后台");
                    OomAdjService.applyForAppAsync(appRecord);
                    FreezerHandler.sendFreezeMessage(appRecord);
                }
            }
        })
        };
    }

}
