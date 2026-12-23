package io.github.adkimsm.cirno.provide;

import io.github.adkimsm.cirno.binder.BinderService;
import io.github.adkimsm.cirno.log.Log;

public class FrozenStateBinder {
    public static FrozenStateBinderFacade getInstance() {
        FrozenStateBinderFacade binder = BinderService.getFrozenStateBinder();
        if (binder == null) {
            Log.w("FrozenStateBinder: binder missing");
        }
        return binder;
    }
}
