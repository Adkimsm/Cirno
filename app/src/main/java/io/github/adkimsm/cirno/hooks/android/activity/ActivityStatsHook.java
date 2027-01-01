package io.github.adkimsm.cirno.hooks.android.activity;

import android.app.usage.UsageEvents;
import android.os.Build;
import android.os.IBinder;

import java.lang.reflect.Field;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import io.github.adkimsm.cirno.reflect.CakeHooker;
import io.github.adkimsm.cirno.reflect.CakeReflection;
import io.github.adkimsm.cirno.entity.AppRecord;
import io.github.adkimsm.cirno.framework.HookTarget;
import io.github.adkimsm.cirno.framework.MethodHook;
import io.github.adkimsm.cirno.services.FreezerService;
import io.github.adkimsm.cirno.services.BackgroundStartProtection;
import io.github.adkimsm.cirno.services.OomAdjService;
import io.github.adkimsm.cirno.threads.FreezerHandler;
import io.github.adkimsm.cirno.utils.SystemChecker;
import io.github.adkimsm.cirno.virtuals.ActivityRecord;

public class ActivityStatsHook extends MethodHook {
    private static final int EVENT_ACTIVITY_DESTROYED = UsageEvents.Event.ACTIVITY_STOPPED + 1;
    private static final Map<IBinder, ActivityRecord> ACTIVITY_RECORDS = new ConcurrentHashMap<>();

    public ActivityStatsHook(ClassLoader classLoader) {
        super(classLoader);
    }

    public static void clearForApp(String packageName, int userId) {
        if (packageName == null || ACTIVITY_RECORDS.isEmpty())
            return;
        ACTIVITY_RECORDS.values().removeIf(
                record -> record.getUserId() == userId && packageName.equals(record.getPackageName()));
    }

    public static void clearAll() {
        ACTIVITY_RECORDS.clear();
    }

    @Override
    protected void onUnhooked() {
        clearAll();
    }

    private static boolean isTrackedEvent(int event) {
        return event == UsageEvents.Event.ACTIVITY_RESUMED
                || event == UsageEvents.Event.ACTIVITY_PAUSED
                || event == UsageEvents.Event.ACTIVITY_STOPPED
                || event == EVENT_ACTIVITY_DESTROYED;
    }

    @Override
    protected HookTarget[] getTargets() {
        Class<?> activityRecordClass = CakeReflection.findClassIfExists("com.android.server.wm.ActivityRecord", classLoader);
        Field tokenField = activityRecordClass == null ? null : CakeReflection.findFieldIfExists(activityRecordClass, "token");
        return new HookTarget[] {
                HookTarget.methodWithFallback("com.android.server.wm.ActivityTaskManagerService", "updateActivityUsageStats",
                        new Object[]{"com.android.server.wm.ActivityRecord", int.class},
                        SystemChecker.isSamsung(classLoader) && Build.VERSION.SDK_INT >= 37
                                ? new Object[]{int.class, "com.android.server.wm.ActivityRecord"} : null, CakeHooker.before(callback -> {
                    Object arg0 = callback.getArg(0);
                    boolean eventFirst = arg0 instanceof Integer;
                    int event = (int) (eventFirst ? arg0 : callback.getArg(1));

                    if (!isTrackedEvent(event))
                        return;

                    Object activityObject = eventFirst ? callback.getArg(1) : arg0;
                    if (activityObject == null)
                        return;

                    IBinder token;
                    try {
                        token = (IBinder) (tokenField != null
                                ? tokenField.get(activityObject)
                                : CakeReflection.getObjectField(activityObject, "token"));
                    } catch (IllegalAccessException e) {
                        token = (IBinder) CakeReflection.getObjectField(activityObject, "token");
                    }
                    if (token == null)
                        return;

                    boolean visibleEvent = event == UsageEvents.Event.ACTIVITY_RESUMED
                            || event == UsageEvents.Event.ACTIVITY_PAUSED;
                    ActivityRecord activityRecord = visibleEvent
                            ? ACTIVITY_RECORDS.computeIfAbsent(token, k -> new ActivityRecord(activityObject))
                            : ACTIVITY_RECORDS.remove(token);

                    if (activityRecord == null)
                        return;

                    AppRecord appRecord = activityRecord.toAppRecord();

                    if (appRecord == null)
                        return;

                    boolean changed = visibleEvent
                            ? appRecord.getAppState().addActivity(activityRecord.getToken())
                            : appRecord.getAppState().removeActivity(activityRecord.getToken());

                    if (appRecord.getAppState().isVisible())
                        BackgroundStartProtection.onActivityVisible(appRecord, appRecord.getAppState());

                    if (!changed)
                        return;

                    if (appRecord.getAppState().isVisible()) {
                        FreezerHandler.cancelNotificationWait(appRecord.getAppState());
                        FreezerService.thaw(appRecord, "进入前台");
                    } else {
                        OomAdjService.applyForAppAsync(appRecord);
                        FreezerHandler.sendFreezeMessage(appRecord, "进入后台");
                    }
                }))
        };
    }

}
