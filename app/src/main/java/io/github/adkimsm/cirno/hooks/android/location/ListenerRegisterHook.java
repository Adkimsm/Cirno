package io.github.adkimsm.cirno.hooks.android.location;

import android.location.LocationRequest;
import android.os.Binder;

import io.github.adkimsm.cirno.framework.HookTarget;
import io.github.adkimsm.cirno.framework.MethodHook;
import io.github.adkimsm.cirno.reflect.CakeHooker;
import io.github.adkimsm.cirno.log.Diagnostics;
import io.github.adkimsm.cirno.services.LocationRegistrationAdapter;
import io.github.adkimsm.cirno.services.LocationRequestScope;

/** Captures public request context, never grants a location exemption. */
public class ListenerRegisterHook extends MethodHook {
    public ListenerRegisterHook(ClassLoader loader) { super(loader); }

    @Override protected HookTarget[] getTargets() {
        return new HookTarget[]{HookTarget.method(LocationRegistrationAdapter.LMS,
                "registerLocationListener", new Object[]{String.class, LocationRequest.class,
                        "android.location.ILocationListener", String.class, String.class, String.class},
                context(2))};
    }

    static CakeHooker.ReplacementCallback context(int listenerIndex) {
        return chain -> {
            LocationRequestScope scope = null;
            try {
                scope = new LocationRequestScope(Binder.getCallingUid(), Binder.getCallingPid(),
                        chain.getArgs().get(listenerIndex));
            } catch (Throwable error) { Diagnostics.warn("定位请求上下文采集失败", error); }
            try {
                return chain.proceed();
            } finally {
                if (scope != null) scope.close();
            }
        };
    }
}
