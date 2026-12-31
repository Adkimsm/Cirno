package io.github.adkimsm.cirno.virtuals;

import android.content.pm.ApplicationInfo;

import java.lang.reflect.Field;

import io.github.adkimsm.cirno.reflect.CakeReflection;
import io.github.adkimsm.cirno.entity.AppRecord;
import io.github.adkimsm.cirno.services.AppService;
import io.github.adkimsm.cirno.utils.FrozenRW;
import io.github.adkimsm.cirno.utils.ProcUtils;

public class ProcessRecord {
    private static volatile Field pidField;
    private final Object instance;
    private final int userId;
    private final int runningUid;
    private final ApplicationInfo applicationInfo;
    private final int uid;
    private final String packageName;
    private final String processName;
    private AppRecord appRecord;
    private volatile boolean frozen;
    private volatile int lastKnownPid;
    private volatile long startTime = ProcUtils.UNKNOWN_START_TIME;
    private volatile FrozenRW.Mode frozenMode;
    private volatile String frozenPath;

    public ProcessRecord(Object instance) {
        this.instance = instance;
        this.userId = CakeReflection.getIntField(instance, "userId");
        this.runningUid = CakeReflection.getIntField(instance, "uid");
        this.applicationInfo = (ApplicationInfo) CakeReflection.getObjectField(instance, "info");
        this.uid = applicationInfo.uid;
        this.packageName = applicationInfo.packageName;
        this.processName = (String) CakeReflection.getObjectField(instance, "processName");
        this.appRecord = AppService.get(packageName, userId);
        ensureStartTime();
    }

    public int getPid() {
        Field field = pidField;
        if (field == null) {
            field = CakeReflection.findField(instance.getClass(), "mPid");
            pidField = field;
        }
        try {
            return field.getInt(instance);
        } catch (IllegalAccessException e) {
            return CakeReflection.getIntField(instance, "mPid");
        }
    }

    public int getLastKnownPid() {
        int pid = getPid();
        return pid > 0 ? pid : lastKnownPid;
    }

    public long ensureStartTime() {
        int pid = getPid();
        if (pid <= 0)
            return startTime;
        if (pid != lastKnownPid || startTime == ProcUtils.UNKNOWN_START_TIME) {
            long observed = ProcUtils.readStartTime(pid);
            lastKnownPid = pid;
            if (observed != ProcUtils.UNKNOWN_START_TIME) {
                startTime = observed;
            }
        }
        return startTime;
    }

    public long getStartTime() {
        return startTime;
    }

    public FrozenRW.Mode getFrozenMode() {
        return frozenMode;
    }

    public String getFrozenPath() {
        return frozenPath;
    }

    public boolean isDeathProcess() {
        return getPid() <= 0;
    }

    public AppRecord getAppRecord() {
        if (appRecord == null)
            appRecord = AppService.get(packageName, userId);
        return appRecord;
    }

    public AppRecord peekAppRecord() { return appRecord; }
    public Object getSystemRecord() { return instance; }

    public int getUserId() {
        return userId;
    }

    public int getRunningUid() {
        return runningUid;
    }

    public String getPackageName() {
        return packageName;
    }

    public String getProcessName() {
        return processName;
    }

    public boolean isFrozen() {
        return frozen;
    }

    public void markFrozen(FrozenRW.Mode mode, String path) {
        this.frozenMode = mode;
        this.frozenPath = path;
        this.frozen = true;
    }

    public void clearFrozen() {
        this.frozen = false;
        this.frozenMode = null;
        this.frozenPath = null;
    }

    public void setFrozen(boolean frozen) {
        this.frozen = frozen;
        if (!frozen) {
            this.frozenMode = null;
            this.frozenPath = null;
        }
    }
}
