package io.github.adkimsm.cirno.utils;

import io.github.adkimsm.cirno.reflect.CakeHooker;
import io.github.adkimsm.cirno.entity.AppRecord;
import io.github.adkimsm.cirno.services.ProcessService;
import io.github.adkimsm.cirno.virtuals.ProcessRecord;

public class AnrHelper {
    public static void processingAnr(CakeHooker.BeforeHookCallback callback, Object app) {
        if (app == null)
            return;
        ProcessRecord processRecord = ProcessService.getProcessRecord(app);
        if (processRecord == null)
            return;
        AppRecord appRecord = processRecord.getAppRecord();
        if (appRecord == null)
            return;
        if (!appRecord.isSystem())
            callback.returnAndSkip(null);
    }
}
