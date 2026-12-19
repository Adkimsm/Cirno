package nep.timeline.cirno.hooks.android.location;

import android.location.LocationRequest;
import android.os.Binder;

import nep.timeline.cirno.framework.HookTarget;
import nep.timeline.cirno.framework.MethodHook;
import nep.timeline.cirno.reflect.CakeHooker;
import nep.timeline.cirno.log.Diagnostics;
import nep.timeline.cirno.services.LocationRegistrationAdapter;
import nep.timeline.cirno.services.LocationRequestScope;

/** Captures public request context, never grants a location exemption. */
public class ListenerRegisterHook extends MethodHook {
    public ListenerRegisterHook(ClassLoader loader) { super(loader, "跟踪定位请求来源"); }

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
