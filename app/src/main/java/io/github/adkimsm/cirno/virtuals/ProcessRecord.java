package io.github.adkimsm.cirno.virtuals;

import android.content.pm.ApplicationInfo;

import io.github.adkimsm.cirno.reflect.CakeReflection;
import io.github.adkimsm.cirno.entity.AppRecord;
import io.github.adkimsm.cirno.services.AppService;

public class ProcessRecord {
    private final Object instance;
    private final int userId;
    private final int runningUid;
    private final ApplicationInfo applicationInfo;
    private final int uid;
    private final String packageName;
    private final String processName;
    private AppRecord appRecord;
    private volatile boolean frozen;

    public ProcessRecord(Object instance) {
        this.instance = instance;
        this.userId = CakeReflection.getIntField(instance, "userId");
        this.runningUid = CakeReflection.getIntField(instance, "uid");
        this.applicationInfo = (ApplicationInfo) CakeReflection.getObjectField(instance, "info");
        this.uid = applicationInfo.uid;
        this.packageName = applicationInfo.packageName;
        this.processName = (String) CakeReflection.getObjectField(instance, "processName");
        this.appRecord = AppService.get(packageName, userId);
    }

    public int getPid() {
        return (int) CakeReflection.getObjectField(instance, "mPid");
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

    public void setFrozen(boolean frozen) {
        this.frozen = frozen;
    }
}
