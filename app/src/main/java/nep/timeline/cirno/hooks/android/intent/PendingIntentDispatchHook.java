package nep.timeline.cirno.hooks.android.intent;

import android.app.ActivityManager;
import android.content.Intent;
import android.os.Binder;
import android.os.Build;
import android.os.Bundle;
import android.os.IBinder;
import android.os.UserHandle;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Objects;

import io.github.libxposed.api.XposedInterface.Chain;
import nep.timeline.cirno.framework.HookTarget;
import nep.timeline.cirno.framework.MethodHook;
import nep.timeline.cirno.framework.XposedInstance;
import nep.timeline.cirno.reflect.CakeHooker;
import nep.timeline.cirno.reflect.CakeReflection;
import nep.timeline.cirno.services.BackgroundStartRuntime;

/** Captures the actual sender before sendInner drops Binder identity. Does not grant or thaw. */
public final class PendingIntentDispatchHook extends MethodHook {
    private static final String RECORD = "com.android.server.am.PendingIntentRecord";
    private static final String AMS = "com.android.server.am.ActivityManagerService";
    private static final String THREAD = "android.app.IApplicationThread";
    private static final String SENDER = "android.content.IIntentSender";
    private static final String RECEIVER = "android.content.IIntentReceiver";
    private static final String[] DERIVED_REFERENCES = {"allIntents", "allResolvedTypes", "requestIntent", "options",
            "activity", "packageName", "featureId", "who"};
    private static final String[] DERIVED_VALUES = {"type", "requestCode", "flags"};
    private static final ThreadLocal<Dispatch> DISPATCHES = new ThreadLocal<>();
    private final ThreadLocal<Entry> entries = new ThreadLocal<>();
    private volatile boolean observing;
    private int serviceType;

    public record Dispatch(Object original, Object actual, int uid, int pid, Object appThread, long epoch,
            int creatorUid, String creatorPackage, boolean ordinaryService) {
        public boolean matches(Object record) {
            return record == actual && epoch == BackgroundStartRuntime.currentEpoch();
        }

        public boolean isOrdinaryService(int callingUid, Object callingPackage) {
            return ordinaryService && creatorUid == callingUid && creatorPackage != null
                    && Objects.equals(creatorPackage, callingPackage);
        }
    }

    private static final class Entry {
        final Object original;
        final int uid;
        final int pid;
        final Object appThread;
        final long epoch;
        Object derived;

        Entry(Object original, int uid, int pid, Object appThread, long epoch) {
            this.original = original;
            this.uid = uid;
            this.pid = pid;
            this.appThread = appThread;
            this.epoch = epoch;
        }
    }

    private int required;

    public PendingIntentDispatchHook(ClassLoader loader) { super(loader); }

    public static Dispatch current() {
        Dispatch dispatch = DISPATCHES.get();
        return dispatch != null && dispatch.epoch == BackgroundStartRuntime.currentEpoch() ? dispatch : null;
    }

    @Override protected HookTarget[] getTargets() throws Throwable {
        int sdk = Build.VERSION.SDK_INT;
        if (sdk < 31 || sdk > 36) return new HookTarget[0];
        boolean hasThread = sdk >= 34;
        Class<?> ams = Class.forName(AMS, false, classLoader);
        Class<?> record = Class.forName(RECORD, false, classLoader);
        serviceType = (int) CakeReflection.getStaticObjectField(ActivityManager.class, "INTENT_SENDER_SERVICE");
        Method entry = require(ams, "sendIntentSender", hasThread,
                SENDER, IBinder.class, int.class, Intent.class, String.class, RECEIVER, String.class, Bundle.class);
        Method sendInner = require(record, "sendInner", hasThread,
                int.class, Intent.class, String.class, IBinder.class, RECEIVER, String.class,
                IBinder.class, String.class, int.class, int.class, int.class, Bundle.class);
        Method forward = require(record, "sendWithResult", hasThread,
                int.class, Intent.class, String.class, IBinder.class, RECEIVER, String.class, Bundle.class);
        if (!XposedInstance.deoptimize(forward)) throw new IllegalStateException("PendingIntent forward deopt");
        HookTarget outer = target(entry, chain -> captureEntry(chain, record, hasThread));
        HookTarget inner = target(sendInner, chain -> captureInner(chain, hasThread));
        required = hasThread ? 3 : 2;
        if (!hasThread) return new HookTarget[] {outer, inner};
        Constructor<?> constructor = CakeReflection.findConstructorExact(record,
                "com.android.server.am.PendingIntentController", RECORD + "$Key", int.class);
        if (!XposedInstance.deoptimize(entry)) throw new IllegalStateException("PendingIntent redirect deopt");
        HookTarget derived = HookTarget.resolve("PendingIntentRecord redirect", ignored -> List.of(constructor),
                ignored -> new CakeHooker.Callback() {
                    @Override public void call(CakeHooker.AfterHookCallback callback) {
                        if (callback.throwable == null && observing) captureDerived(callback.getThisObject());
                    }
                });
        return new HookTarget[] {outer, derived, inner};
    }

    private static HookTarget target(Method method, CakeHooker.ReplacementCallback callback) {
        return HookTarget.resolve(method.getName(), ignored -> List.of(method), ignored -> callback);
    }

    private static Method require(Class<?> owner, String name, boolean hasThread, Object... tail) {
        Object[] args = tail;
        if (hasThread) {
            args = new Object[tail.length + 1];
            args[0] = THREAD;
            System.arraycopy(tail, 0, args, 1, tail.length);
        }
        Method method = CakeReflection.findMethodExact(owner, name, args);
        if (method.getReturnType() != int.class) throw new IllegalStateException("PendingIntent signature: " + name);
        return method;
    }

    @Override protected void onHooked() {
        if (getInstalledHandleCount() != required) unhook();
        else observing = true;
    }

    @Override protected boolean isReady() { return observing; }

    @Override protected void onUnhooked() { observing = false; }

    private void captureDerived(Object actual) {
        Entry entry = entries.get();
        if (entry == null || entry.derived != null || entry.epoch != BackgroundStartRuntime.currentEpoch()
                || entry.uid != Binder.getCallingUid() || entry.pid != Binder.getCallingPid()) return;
        Object original = entry.original;
        Object sourceKey = CakeReflection.getObjectField(original, "key");
        Object actualKey = CakeReflection.getObjectField(actual, "key");
        if (sourceKey == null || actualKey == null || CakeReflection.getIntField(sourceKey, "userId") != -2
                || CakeReflection.getIntField(actualKey, "userId") != UserHandle.getUserHandleForUid(entry.uid).hashCode()
                || CakeReflection.getIntField(original, "uid") != CakeReflection.getIntField(actual, "uid")
                || CakeReflection.getObjectField(original, "controller") != CakeReflection.getObjectField(actual, "controller"))
            return;
        for (String field : DERIVED_REFERENCES) {
            if (CakeReflection.getObjectField(sourceKey, field) != CakeReflection.getObjectField(actualKey, field)) return;
        }
        for (String field : DERIVED_VALUES) {
            if (CakeReflection.getIntField(sourceKey, field) != CakeReflection.getIntField(actualKey, field)) return;
        }
        entry.derived = actual;
    }

    private Object captureEntry(Chain chain, Class<?> record,
            boolean hasThread) throws Throwable {
        if (!observing) return chain.proceed();
        Entry next = null;
        try {
            var args = chain.getArgs();
            Object original = args.get(hasThread ? 1 : 0);
            if (record.isInstance(original)) {
                next = new Entry(original, Binder.getCallingUid(), Binder.getCallingPid(),
                        hasThread ? args.get(0) : null, BackgroundStartRuntime.currentEpoch());
            }
        } catch (Throwable ignored) { /* missing evidence does not change the send */ }
        Entry previous = entries.get();
        if (next == null) entries.remove();
        else entries.set(next);
        try {
            return chain.proceed();
        } finally {
            if (previous == null) entries.remove();
            else entries.set(previous);
        }
    }

    private Object captureInner(Chain chain, boolean hasThread)
            throws Throwable {
        if (!observing) return chain.proceed();
        Dispatch next = null;
        try {
            Object actual = chain.getThisObject();
            int uid = Binder.getCallingUid();
            int pid = Binder.getCallingPid();
            long epoch = BackgroundStartRuntime.currentEpoch();
            Object thread = hasThread ? chain.getArgs().get(0) : null;
            Entry entry = entries.get();
            // Without explicit derivation evidence a different record has no link to the outer
            // PendingIntent. Still capture the identity seen by the real sendInner itself.
            Object original = entry != null && (entry.original == actual || entry.derived == actual) && entry.uid == uid
                    && entry.pid == pid && entry.appThread == thread && entry.epoch == epoch ? entry.original : null;
            Object key = CakeReflection.getObjectField(actual, "key");
            next = new Dispatch(original, actual, uid, pid, thread, epoch,
                    CakeReflection.getIntField(actual, "uid"), (String) CakeReflection.getObjectField(key, "packageName"),
                    CakeReflection.getIntField(key, "type") == serviceType);
        } catch (Throwable ignored) { /* missing evidence does not change the send */ }
        Dispatch previous = DISPATCHES.get();
        if (next == null) DISPATCHES.remove();
        else DISPATCHES.set(next);
        try {
            return chain.proceed();
        } finally {
            if (previous == null) DISPATCHES.remove();
            else DISPATCHES.set(previous);
        }
    }
}
