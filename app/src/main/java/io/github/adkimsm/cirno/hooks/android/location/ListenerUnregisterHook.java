package io.github.adkimsm.cirno.hooks.android.location;

import io.github.adkimsm.cirno.framework.HookTarget;
import io.github.adkimsm.cirno.framework.MethodHook;
import io.github.adkimsm.cirno.services.LocationRegistrationAdapter;

/** Unregister context is not ownership: real removed registrations identify their owners. */
public class ListenerUnregisterHook extends MethodHook {
    public ListenerUnregisterHook(ClassLoader loader) { super(loader); }

    @Override protected HookTarget[] getTargets() {
        return new HookTarget[]{HookTarget.method(LocationRegistrationAdapter.LMS,
                "unregisterLocationListener", new Object[]{"android.location.ILocationListener"},
                ListenerRegisterHook.context(0))};
    }
}
