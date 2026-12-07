package nep.timeline.cirno.hooks.android.activity;

import android.content.IntentSender;
import android.os.Binder;
import android.os.Build;

import nep.timeline.cirno.framework.HookTarget;

/** Correlates the platform's accepted quiet-profile action with its asynchronous unlock send. */
public final class QuietProfileContinuationHook extends ComponentGateHook {
    public QuietProfileContinuationHook(ClassLoader loader) { super(loader); }

    @Override protected HookTarget[] getTargets() {
        if (Build.VERSION.SDK_INT < 31 || Build.VERSION.SDK_INT > 36) return new HookTarget[0];
        var request = method("com.android.server.pm.UserManagerService", "requestQuietModeEnabled", boolean.class,
                String.class, boolean.class, int.class, IntentSender.class, int.class);
        deopt(request);
        return new HookTarget[]{outer(request, chain -> {
            IntentSender target = null;
            boolean prepared = false;
            if (isOperational()) try {
                if (!(boolean) chain.getArgs().get(1)) {
                    target = (IntentSender) chain.getArgs().get(3);
                    prepared = ActivityStartGateHook.prepareQuietContinuation(target, Binder.getCallingUid(),
                            Binder.getCallingPid(), (int) chain.getArgs().get(2));
                }
            } catch (Throwable ignored) { /* keep original request */ }
            try { return chain.proceed(); }
            catch (Throwable error) {
                if (prepared) ActivityStartGateHook.cancelQuietContinuation(target);
                throw error;
            }
        })};
    }

    @Override protected void onHooked() {
        if (getInstalledHandleCount() == 1) installInner();
        else unhook();
    }
}
