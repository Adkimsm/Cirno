package io.github.adkimsm.cirno.virtuals;

import android.os.IBinder;

import io.github.adkimsm.cirno.reflect.CakeReflection;
import lombok.Getter;
import io.github.adkimsm.cirno.entity.AppRecord;
import io.github.adkimsm.cirno.services.AppService;

@Getter
public class ActivityRecord {
    private final Object instance;
    private final String packageName;
    private final int userId;
    private final IBinder token;

    public ActivityRecord(Object instance) {
        this.instance = instance;
        this.packageName = (String) CakeReflection.getObjectField(instance, "packageName");
        this.userId = CakeReflection.getIntField(instance, "mUserId");
        this.token = (IBinder) CakeReflection.getObjectField(instance, "token");
    }

    public AppRecord toAppRecord() {
        return AppService.get(packageName, userId);
    }
}
