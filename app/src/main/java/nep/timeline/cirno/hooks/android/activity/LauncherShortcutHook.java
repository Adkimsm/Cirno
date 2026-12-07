package nep.timeline.cirno.hooks.android.activity;

import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.graphics.Rect;
import android.os.Binder;
import android.os.Build;
import android.os.Bundle;
import android.os.IBinder;
import android.os.UserHandle;

import java.lang.reflect.Method;

import io.github.libxposed.api.XposedInterface.Chain;
import nep.timeline.cirno.binder.NotificationIntents;
import nep.timeline.cirno.framework.HookTarget;
import nep.timeline.cirno.reflect.CakeReflection;
import nep.timeline.cirno.services.BackgroundStartPolicy.CallerState;

/** Associates the actual ActivityStarter instances with a platform-checked shortcut batch. */
public final class LauncherShortcutHook extends ComponentGateHook {
    private static final String LAUNCHER = "com.android.server.pm.LauncherAppsService$LauncherAppsImpl";
    private static final String WM = "com.android.server.wm.";
    private static final String CONTROLLER = WM + "ActivityStartController";
    private static final String STARTER = WM + "ActivityStarter";
    private static final int MAX_STEPS = 32;
    private static final ThreadLocal<Origin> ORIGIN = new ThreadLocal<>();
    private static final ThreadLocal<Batch> BATCH = new ThreadLocal<>();
    private Method obtain;

    public LauncherShortcutHook(ClassLoader loader) { super(loader); }

    @Override protected HookTarget[] getTargets() {
        int sdk = Build.VERSION.SDK_INT;
        if (sdk < 31 || sdk > 36) return new HookTarget[0];
        Method entry = method(LAUNCHER, "startShortcut", boolean.class, String.class, String.class,
                String.class, String.class, Rect.class, Bundle.class, int.class);
        Method checked = method(LAUNCHER, "startShortcutIntentsAsPublisher", boolean.class, Intent[].class,
                String.class, String.class, Bundle.class, int.class);
        Method local = method(WM + "ActivityTaskManagerService$LocalService", "startActivitiesAsPackage", int.class,
                String.class, String.class, int.class, Intent[].class, Bundle.class);
        Method start = method(CONTROLLER, "startActivities", int.class, "android.app.IApplicationThread", int.class,
                int.class, int.class, String.class, String.class, Intent[].class, String[].class, IBinder.class,
                WM + "SafeActivityOptions", int.class, String.class, "com.android.server.am.PendingIntentRecord",
                sdk == 34 || sdk == 35 ? "android.app.BackgroundStartPrivileges" : boolean.class);
        obtain = method(CONTROLLER, "obtainStarter", STARTER, Intent.class, String.class);
        for (Method required : new Method[]{entry, checked, local, start, obtain}) deopt(required);
        if (sdk >= 33) deopt(method(LAUNCHER, "startShortcutInner", boolean.class, int.class, int.class, int.class,
                String.class, String.class, String.class, String.class, Rect.class, Bundle.class, int.class));
        return new HookTarget[]{outer(entry, this::entry), outer(checked, this::checked), outer(start, this::start)};
    }

    @Override protected void onHooked() {
        if (getInstalledHandleCount() == 3) installInner(new Boundary(obtain, this::obtain, false));
        else unhook();
    }

    private Object entry(Chain chain) throws Throwable {
        Origin next = null;
        if (isOperational()) try {
            var args = chain.getArgs();
            next = new Origin(chain.getThisObject(), Binder.getCallingUid(), Binder.getCallingPid(),
                    (String) args.get(1), (int) args.get(6));
        } catch (Throwable ignored) { /* leave uncorrelated */ }
        Origin old = ORIGIN.get();
        set(ORIGIN, next);
        try { return chain.proceed(); }
        finally { set(ORIGIN, old); }
    }

    private Object checked(Chain chain) throws Throwable {
        Origin origin = ORIGIN.get();
        Batch next = null;
        if (isOperational() && origin != null && origin.owner() == chain.getThisObject()) try {
            var args = chain.getArgs();
            Intent[] intents = (Intent[]) args.get(0);
            if (intents.length > 0 && intents.length <= MAX_STEPS && origin.user() == (int) args.get(4)
                    && origin.publisher().equals(args.get(1))) next = new Batch(this, origin, intents);
        } catch (Throwable ignored) { /* leave uncorrelated */ }
        Batch old = BATCH.get();
        set(BATCH, next);
        try { return chain.proceed(); }
        finally { set(BATCH, old); }
    }

    private Object start(Chain chain) throws Throwable {
        Batch batch = BATCH.get();
        if (!isOperational() || batch == null) return chain.proceed();
        boolean own = false;
        try {
            var args = chain.getArgs();
            own = batch.controller == null && batch.intents == args.get(6) && args.get(12) == null
                    && batch.origin.publisher().equals(args.get(4)) && batch.origin.user() == (int) args.get(10);
            if (own) batch.controller = chain.getThisObject();
        } catch (Throwable ignored) { /* leave uncorrelated */ }
        set(BATCH, own ? batch : null);
        try { return chain.proceed(); }
        finally { set(BATCH, batch); }
    }

    private Object obtain(Chain chain) throws Throwable {
        Object result = chain.proceed();
        Batch batch = BATCH.get();
        if (batch == null || batch.controller != chain.getThisObject() || batch.built >= batch.intents.length) return result;
        try {
            Intent resolved = (Intent) chain.getArgs().get(0);
            Intent expected = NotificationIntents.routingCopy(batch.intents[batch.built]);
            if (expected.getComponent() == null) expected.setComponent(resolved.getComponent());
            if ("startActivityInPackage".equals(chain.getArgs().get(1))
                    && NotificationIntents.sameResolvedFilter(expected, resolved)) {
                batch.starters[batch.built++] = new Step(result, resolved);
            }
        } catch (Throwable ignored) { /* leave uncorrelated */ }
        return result;
    }

    static CallerState caller(Object starter, Intent intent, ActivityInfo info, Object atm) {
        Batch batch = BATCH.get();
        if (batch == null || !batch.hook.isOperational() || batch.built != batch.intents.length
                || batch.next >= batch.built || !matchesTarget(info, intent, batch.origin.user())) return CallerState.UNKNOWN;
        Step step = batch.starters[batch.next];
        if (step.starter() != starter || !NotificationIntents.sameResolvedFilter(step.intent(), intent)) return CallerState.UNKNOWN;
        batch.next++;
        Object launcher = CakeReflection.callMethod(atm, "getProcessController", batch.origin.pid(), batch.origin.uid());
        return ComponentCaller.fromWindowProcess(launcher, batch.origin.uid(), batch.origin.pid(), null, null);
    }

    private static boolean matchesTarget(ActivityInfo info, Intent intent, int user) {
        return info != null && info.applicationInfo != null && info.applicationInfo.uid >= 0 && intent != null
                && UserHandle.getUserHandleForUid(info.applicationInfo.uid).hashCode() == user
                && new ComponentName(info.packageName, info.name).equals(intent.getComponent());
    }

    private static <T> void set(ThreadLocal<T> local, T value) {
        if (value == null) local.remove();
        else local.set(value);
    }

    private record Origin(Object owner, int uid, int pid, String publisher, int user) {}
    private record Step(Object starter, Intent intent) {}
    private static final class Batch {
        final LauncherShortcutHook hook;
        final Origin origin;
        final Intent[] intents;
        final Step[] starters;
        Object controller;
        int built, next;

        Batch(LauncherShortcutHook hook, Origin origin, Intent[] intents) {
            this.hook = hook;
            this.origin = origin;
            this.intents = intents;
            starters = new Step[intents.length];
        }
    }
}
