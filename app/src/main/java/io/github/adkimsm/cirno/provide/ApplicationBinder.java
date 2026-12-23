package io.github.adkimsm.cirno.provide;

import io.github.adkimsm.cirno.binder.BinderService;
import io.github.adkimsm.cirno.log.Log;

public class ApplicationBinder {
    public static ApplicationBinderFacade getInstance() {
        ApplicationBinderFacade binder = BinderService.getApplicationBinder();
        if (binder == null) {
            Log.w("ApplicationBinder: binder missing");
        }
        return binder;
    }
}
