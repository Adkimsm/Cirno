package nep.timeline.cirno.hooks.android.location;

import nep.timeline.cirno.framework.HookTarget;
import nep.timeline.cirno.framework.MethodHook;
import nep.timeline.cirno.services.LocationRegistrationAdapter;

/** Unregister context is not ownership: real removed registrations identify their owners. */
public class ListenerUnregisterHook extends MethodHook {
    public ListenerUnregisterHook(ClassLoader loader) { super(loader, "跟踪定位注销"); }

    @Override protected HookTarget[] getTargets() {
        return new HookTarget[]{HookTarget.method(LocationRegistrationAdapter.LMS,
                "unregisterLocationListener", new Object[]{"android.location.ILocationListener"},
                ListenerRegisterHook.context(0))};
    }
}
