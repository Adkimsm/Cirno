package io.github.adkimsm.cirno.provide;

import io.github.adkimsm.cirno.binder.BinderService;

public final class BatteryOptimizationBinder {
    private BatteryOptimizationBinder() {
    }

    public static BatteryOptimizationBinderFacade getInstance() {
        return BinderService.getBatteryOptimizationBinder();
    }
}
