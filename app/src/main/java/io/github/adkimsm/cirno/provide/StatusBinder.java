package io.github.adkimsm.cirno.provide;

import io.github.adkimsm.cirno.binder.BinderService;
import io.github.adkimsm.cirno.log.Log;

public class StatusBinder {
    public static StatusBinderFacade getInstance() {
        StatusBinderFacade binder = BinderService.getStatusBinder();
        if (binder == null) {
            Log.w("StatusBinder: binder missing");
        }
        return binder;
    }
}
