package io.github.adkimsm.cirno.utils;

import io.github.adkimsm.cirno.reflect.CakeReflection;
import lombok.Setter;
import io.github.adkimsm.cirno.entity.AppRecord;

public class ForceAppStandbyListener {
    @Setter
    private static Object instance;

    public static Object getInstance() {
        return instance;
    }

    public static void restoreInstance(Object obj) {
        instance = obj;
    }

    public static void removeAlarmsForUid(AppRecord appRecord) {
        if (instance == null)
            return;

        CakeReflection.callMethod(instance, "removeAlarmsForUid", appRecord.getUid());
    }
}
