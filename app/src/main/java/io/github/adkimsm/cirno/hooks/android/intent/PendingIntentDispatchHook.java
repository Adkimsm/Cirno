package io.github.adkimsm.cirno.hooks.android.intent;

import android.app.ActivityManager;
import android.content.ComponentName;
import android.content.pm.ComponentInfo;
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
import io.github.adkimsm.cirno.framework.HookTarget;
import io.github.adkimsm.cirno.framework.MethodHook;
import io.github.adkimsm.cirno.framework.XposedInstance;
import io.github.adkimsm.cirno.hooks.android.audio.SendMediaButtonHook;
import io.github.adkimsm.cirno.hooks.android.activity.ActivityStartGateHook;
import io.github.adkimsm.cirno.reflect.CakeHooker;
import io.github.adkimsm.cirno.reflect.CakeReflection;
import io.github.adkimsm.cirno.services.BackgroundStartRuntime;
import io.github.adkimsm.cirno.services.MediaActivitySequence;
import io.github.adkimsm.cirno.binder.NotificationIntents;
import io.github.adkimsm.cirno.binder.HookInteractionService;
import io.github.adkimsm.cirno.binder.InteractionProtocol;

/** Captures the actual sender before sendInner drops Binder identity. Does not grant or thaw. */
public final class PendingIntentDispatchHook extends MethodHook {
    private static final String RECORD = "com.android.server.am.PendingIntentRecord";
    private static final String AMS = "com.android.server.am.ActivityManagerService";
    private static final String ATMS = "com.android.server.wm.ActivityTaskManagerService";
    private static final String THREAD = "android.app.IApplicationThread";
    private static final String SENDER = "android.content.IIntentSender";
    private static final String RECEIVER = "android.content.IIntentReceiver";
    private static final String[] DERIVED_REFERENCES = {"allIntents", "allResolvedTypes", "requestIntent", "options",
            "activity", "packageName", "featureId", "who"};
    private static final String[] DERIVED_VALUES = {"type", "requestCode", "flags"};
    private static final ThreadLocal<Dispatch> DISPATCHES = new ThreadLocal<>();
    private static final ThreadLocal<HookInteractionService.DispatchAuthorization> AUTHORIZATION = new ThreadLocal<>();
    private static final ThreadLocal<Entry> ENTRIES = new ThreadLocal<>();
    private static final ThreadLocal<Media> MEDIA = new ThreadLocal<>();
    private static final ThreadLocal<MediaBatch> MEDIA_BATCH = new ThreadLocal<>();
    private static final ThreadLocal<Continuation> CONTINUATION = new ThreadLocal<>();
    private static final ThreadLocal<Boolean> AUTOMATIC = new ThreadLocal<>();

    static void setDispatchForTest(Dispatch dispatch, boolean automatic) {
        DISPATCHES.set(dispatch);
        AUTOMATIC.set(automatic);
    }

    static void setAutomaticForTest(boolean automatic) {
        AUTOMATIC.set(automatic);
    }

    static void clearDispatchForTest() {
        DISPATCHES.remove();
        AUTOMATIC.remove();
    }
    private volatile boolean observing;
    private int activityType, serviceType, foregroundServiceType, broadcastType;

    private static final class Media {
        final SendMediaButtonHook.MediaReceiver receiver;
        final ComponentName component;
        final boolean activity;
        final int count;
        MediaActivitySequence steps;
        boolean batching;
        int built;
        Intent requestIntent;
        ComponentName resolved;
        Object request;
        final java.util.ArrayList<Object> starters = new java.util.ArrayList<>();
        int uid = -1;
        long version;

        Media(SendMediaButtonHook.MediaReceiver receiver, ComponentName component, boolean activity, int count) {
            this.receiver = receiver;
            this.component = component;
            this.activity = activity;
            this.count = count;
        }

        boolean matches(ComponentInfo info, Intent intent, int user) {
            if (info == null || info.applicationInfo == null || intent == null || info.applicationInfo.uid < 0
                    || user != UserHandle.getUserHandleForUid(info.applicationInfo.uid).hashCode()
                    || !receiver.matchesReceiver(info, user) || !receiver.canRecover()) return false;
            var actual = new ComponentName(info.packageName, info.name);
            if (component != null && !component.equals(actual)) return false;
            if (intent.getComponent() != null && !intent.getComponent().equals(actual)) return false;
            long actualVersion = CakeReflection.getLongField(info.applicationInfo, "longVersionCode");
            if (resolved == null) {
                resolved = actual;
                uid = info.applicationInfo.uid;
                version = actualVersion;
            }
            return resolved.equals(actual) && uid == info.applicationInfo.uid && version == actualVersion;
        }
    }

    private record MediaBatch(Object controller, Media media, Intent[] intents, MediaActivitySequence steps) {}
    private static final class Continuation {
        final ActivityStartGateHook.ContinuationTarget target;
        boolean used;
        Continuation(ActivityStartGateHook.ContinuationTarget target) { this.target = target; }
    }

    public static ActivityStartGateHook.ContinuationTarget takeContinuation(Dispatch dispatch, android.content.pm.ActivityInfo info, Intent intent) {
        var continuation = CONTINUATION.get();
        if (dispatch == null || current() != dispatch || continuation == null || continuation.used
                || !continuation.target.matches(info, intent)) return null;
        continuation.used = true;
        return continuation.target.bind(info, intent);
    }

    public record Dispatch(Object original, Object actual, int uid, int pid, Object appThread, long epoch,
            int creatorUid, String creatorPackage, boolean ordinaryService, boolean broadcast, boolean foregroundService) {
        public boolean matches(Object record) {
            return record == actual && epoch == BackgroundStartRuntime.currentEpoch();
        }

        public boolean isOrdinaryService(int callingUid, Object callingPackage) {
            return isService(callingUid, callingPackage, false);
        }

        public boolean isService(int callingUid, Object callingPackage, boolean foreground) {
            return (foreground ? foregroundService : ordinaryService) && creatorUid == callingUid && creatorPackage != null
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
        HookInteractionService.DispatchAuthorization authorization;
        ActivityStartGateHook.ContinuationTarget continuation;
        boolean automatic;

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

    public static boolean automatic(Dispatch dispatch) {
        return dispatch != null && current() == dispatch && Boolean.TRUE.equals(AUTOMATIC.get());
    }

    public static HookInteractionService.DispatchAuthorization authorization(Object record) {
        Dispatch dispatch = current();
        return dispatch != null && dispatch.matches(record) ? AUTHORIZATION.get() : null;
    }

    public static SendMediaButtonHook.MediaReceiver mediaBroadcast() {
        var dispatch = current();
        var media = MEDIA.get();
        return dispatch != null && dispatch.broadcast && media != null ? media.receiver : null;
    }

    public static boolean matchesMediaComponent(Dispatch dispatch, ComponentInfo info, Intent intent, int user, boolean activity) {
        var media = MEDIA.get();
        return dispatch != null && current() == dispatch && media != null && media.activity == activity
                && (activity || dispatch.ordinaryService || dispatch.foregroundService)
                && (!activity || media.count == 1)
                && media.matches(info, intent, user);
    }

    public static boolean claimMediaActivity(Dispatch dispatch, Object starter, Object request, ComponentInfo info, Intent intent, int user) {
        var media = MEDIA.get();
        if (dispatch != null && current() == dispatch && media != null && media.activity && media.count > 1) {
            if (!media.receiver.canRecover() || media.steps == null || !media.steps.take(starter, request, mediaTarget(info, user))) return false;
            media.requestIntent = NotificationIntents.routingCopy(intent);
            return true;
        }
        if (!matchesMediaComponent(dispatch, info, intent, user, true) || request == null
                || (media.request != null && media.request != request)) return false;
        media.request = request;
        media.requestIntent = NotificationIntents.routingCopy(intent);
        return true;
    }

    public static boolean matchesMediaActivity(Dispatch dispatch, Object request, ComponentInfo info, Intent intent, int user) {
        var media = MEDIA.get();
        if (dispatch == null || current() != dispatch || media == null || !media.activity || !media.receiver.canRecover()) return false;
        return media.count > 1 ? media.steps != null && media.steps.matches(request, mediaTarget(info, user))
                    && NotificationIntents.sameResolvedFilter(media.requestIntent, intent)
                : media.request == request && media.matches(info, intent, user)
                        && NotificationIntents.sameResolvedFilter(media.requestIntent, intent);
    }

    public static void finishMediaActivity(Dispatch dispatch, Object request, boolean success) {
        var media = MEDIA.get();
        if (dispatch != null && current() == dispatch && media != null && media.steps != null) media.steps.finish(request, success);
    }

    private static MediaActivitySequence.Target mediaTarget(ComponentInfo info, int user) {
        if (info == null || info.applicationInfo == null || info.applicationInfo.uid < 0
                || user != UserHandle.getUserHandleForUid(info.applicationInfo.uid).hashCode()) return null;
        return new MediaActivitySequence.Target(info.packageName, info.name, info.applicationInfo.uid, user,
                CakeReflection.getLongField(info.applicationInfo, "longVersionCode"));
    }

    @Override protected HookTarget[] getTargets() throws Throwable {
        int sdk = Build.VERSION.SDK_INT;
        if (sdk < 31) return new HookTarget[0];
        boolean hasThread = sdk >= 34;
        Class<?> ams = Class.forName(AMS, false, classLoader);
        Class<?> record = Class.forName(RECORD, false, classLoader);
        activityType = (int) CakeReflection.getStaticObjectField(ActivityManager.class, "INTENT_SENDER_ACTIVITY");
        serviceType = (int) CakeReflection.getStaticObjectField(ActivityManager.class, "INTENT_SENDER_SERVICE");
        foregroundServiceType = (int) CakeReflection.getStaticObjectField(ActivityManager.class, "INTENT_SENDER_FOREGROUND_SERVICE");
        broadcastType = (int) CakeReflection.getStaticObjectField(ActivityManager.class, "INTENT_SENDER_BROADCAST");
        Method entry = require(ams, "sendIntentSender", hasThread,
                SENDER, IBinder.class, int.class, Intent.class, String.class, RECEIVER, String.class, Bundle.class);
        Method sendInner = sendInner(record, hasThread,
                int.class, Intent.class, String.class, IBinder.class, RECEIVER, String.class,
                IBinder.class, String.class, int.class, int.class, int.class, Bundle.class);
        Method forward;
        try { forward = require(record, "sendWithResult", hasThread,
                int.class, Intent.class, String.class, IBinder.class, RECEIVER, String.class, Bundle.class); }
        catch (NoSuchMethodError absent) {
            forward = CakeReflection.findMethodExact(record, "send", int.class, Intent.class, String.class,
                    IBinder.class, RECEIVER, String.class, Bundle.class);
            if (forward.getReturnType() != void.class) throw new IllegalStateException("PendingIntent send contract");
        }
        if (!XposedInstance.deoptimize(entry) || !XposedInstance.deoptimize(sendInner) || !XposedInstance.deoptimize(forward))
            throw new IllegalStateException("PendingIntent dispatch deopt");
        Object[] extendedEntry = java.util.Arrays.copyOf(entry.getParameterTypes(), entry.getParameterCount() + 2, Object[].class);
        extendedEntry[extendedEntry.length - 2] = int.class;
        extendedEntry[extendedEntry.length - 1] = int.class;
        Method oemEntry = CakeReflection.findMethodExactIfExists(ams, "sendIntentSender", extendedEntry);
        if (oemEntry != null && (oemEntry.getReturnType() != int.class || !XposedInstance.deoptimize(oemEntry)))
            throw new IllegalStateException("PendingIntent extended dispatch deopt");
        Method activitySender = CakeReflection.findMethodExact(Class.forName(ATMS, false, classLoader),
                "startActivityIntentSender", activitySenderArgs());
        if (activitySender.getReturnType() != int.class || !XposedInstance.deoptimize(activitySender))
            throw new IllegalStateException("Activity PendingIntent transport unavailable");
        HookTarget outer = target(entry, chain -> captureEntry(chain, record, hasThread ? 1 : 0, hasThread ? 4 : 3,
                hasThread, false));
        HookTarget atms = target(activitySender, chain -> captureEntry(chain, record, 1, 3, hasThread, true));
        HookTarget inner = target(sendInner, chain -> captureInner(chain, hasThread));
        Method batch = resolveActivityBatch(classLoader, sdk);
        Method info;
        boolean inlinedInfo;
        Class<?> starter = CakeReflection.findClass("com.android.server.wm.ActivityStarter", classLoader);
        info = CakeReflection.findMethodExactIfExists(starter, "setActivityInfo", android.content.pm.ActivityInfo.class);
        inlinedInfo = info == null;
        if (inlinedInfo) info = CakeReflection.findMethodExact("com.android.server.wm.ActivityStartController", classLoader,
                "obtainStarter", Intent.class, String.class);
        CakeReflection.findField(CakeReflection.findClass("com.android.server.wm.ActivityStarter", classLoader), "mController");
        CakeReflection.findField(CakeReflection.findClass("com.android.server.wm.ActivityStarter", classLoader), "mRequest");
        if (!info.getReturnType().getName().equals("com.android.server.wm.ActivityStarter")
                || !XposedInstance.deoptimize(batch) || !XposedInstance.deoptimize(info))
            throw new IllegalStateException("Media Activity stack contract");
        HookTarget mediaBatch = target(batch, this::captureMediaBatch);
        HookTarget mediaInfo = target(info, chain -> captureMediaInfo(chain, inlinedInfo));
        var targets = new java.util.ArrayList<>(List.of(outer, atms, inner, mediaBatch, mediaInfo));
        if (inlinedInfo) {
            Method execute = CakeReflection.findMethodExact(starter, "execute");
            if (execute.getReturnType() != int.class || !XposedInstance.deoptimize(execute))
                throw new IllegalStateException("Media Activity batch execution contract");
            targets.add(target(execute, this::captureResolvedBatch));
        }
        if (!hasThread) { required = targets.size(); return targets.toArray(new HookTarget[0]); }
        Constructor<?> constructor = CakeReflection.findConstructorExact(record,
                "com.android.server.am.PendingIntentController", RECORD + "$Key", int.class);
        if (!XposedInstance.deoptimize(entry)) throw new IllegalStateException("PendingIntent redirect deopt");
        HookTarget derived = HookTarget.resolve("PendingIntentRecord redirect", ignored -> List.of(constructor),
                ignored -> new CakeHooker.Callback() {
                    @Override public void call(CakeHooker.AfterHookCallback callback) {
                        if (callback.throwable == null && observing) captureDerived(callback.getThisObject());
                    }
                });
        targets.add(derived);
        required = targets.size();
        return targets.toArray(new HookTarget[0]);
    }

    public static Method resolveActivityBatch(ClassLoader loader, int sdk) {
        Class<?> controller = CakeReflection.findClass("com.android.server.wm.ActivityStartController", loader);
        Object[][] candidates = activityBatchCandidates(sdk);
        for (Object[] args : candidates) {
            Method batch = CakeReflection.findMethodExactIfExists(controller, "startActivities", args);
            if (batch == null) continue;
            if (batch.getReturnType() != int.class) throw new IllegalStateException("Unexpected return: " + batch);
            return batch;
        }
        throw new NoSuchMethodError("ActivityStartController.startActivities: SDK " + sdk);
    }

    static Object[][] activityBatchCandidates(int sdk) {
        // Some Android 15 builds already use the Android 16 boolean tail for both dispatch paths.
        return sdk == 35 ? new Object[][]{activityBatchArgs(35), activityBatchArgs(36)}
                : new Object[][]{activityBatchArgs(sdk)};
    }

    public static Object[] activityBatchArgs(int sdk) {
        return new Object[]{THREAD, int.class, int.class, int.class, String.class, String.class,
                Intent[].class, String[].class, IBinder.class, "com.android.server.wm.SafeActivityOptions", int.class,
                String.class, RECORD, sdk == 34 || sdk == 35 ? "android.app.BackgroundStartPrivileges" : boolean.class};
    }

    private Object captureMediaBatch(Chain chain) throws Throwable {
        MediaBatch next = null;
        var media = MEDIA.get();
        var dispatch = current();
        if (observing && dispatch != null && media != null && media.activity && media.count > 1 && !media.batching) try {
            var args = chain.getArgs();
            var intents = (Intent[]) args.get(6);
            var types = (String[]) args.get(7);
            if (args.get(0) == null && args.get(12) == dispatch.actual() && (int) args.get(1) == dispatch.creatorUid()
                    && (int) args.get(2) == dispatch.pid() && (int) args.get(3) == dispatch.uid()
                    && Objects.equals(args.get(4), dispatch.creatorPackage()) && intents.length == media.count
                    && types.length == intents.length && media.receiver.matchesUser((int) args.get(10))) {
                Intent[] copies = new Intent[intents.length];
                for (int i = 0; i < copies.length; i++) copies[i] = NotificationIntents.routingCopy(Objects.requireNonNull(intents[i]));
                media.batching = true;
                media.steps = new MediaActivitySequence(copies.length);
                next = new MediaBatch(chain.getThisObject(), media, copies, media.steps);
            }
        } catch (Throwable ignored) { /* an unverified stack has no hardware authorization */ }
        var previous = MEDIA_BATCH.get();
        if (next == null) MEDIA_BATCH.remove();
        else MEDIA_BATCH.set(next);
        try { return chain.proceed(); }
        finally {
            if (next != null) next.steps().reject();
            if (previous == null) MEDIA_BATCH.remove();
            else MEDIA_BATCH.set(previous);
        }
    }

    private Object captureMediaInfo(Chain chain, boolean inlined) throws Throwable {
        Object result = chain.proceed();
        try {
            if (!inlined) captureMediaInfo(chain.getThisObject(), chain.getArgs().get(0));
            else {
                var batch = MEDIA_BATCH.get();
                if (batch != null && batch.media() == MEDIA.get() && batch.controller() == chain.getThisObject()) {
                    var starters = batch.media().starters;
                    if (result == null || starters.size() >= batch.intents().length
                            || starters.stream().anyMatch(saved -> saved == result)) batch.steps().reject();
                    else starters.add(result);
                }
            }
        } catch (Throwable ignored) { /* keep the original return */ }
        return result;
    }

    private Object captureResolvedBatch(Chain chain) throws Throwable {
        var batch = MEDIA_BATCH.get();
        if (batch != null && batch.media() == MEDIA.get() && batch.media().built == 0) try {
            var starters = batch.media().starters;
            // startActivities builds every request before executing the first starter.
            if (starters.size() != batch.intents().length || starters.get(0) != chain.getThisObject())
                batch.steps().reject();
            else for (Object starter : starters) {
                Object request = CakeReflection.getObjectField(starter, "mRequest");
                captureMediaInfo(starter, CakeReflection.getObjectField(request, "activityInfo"));
            }
        } catch (Throwable ignored) { batch.steps().reject(); }
        return chain.proceed();
    }

    private void captureMediaInfo(Object starter, Object activityInfo) {
        var batch = MEDIA_BATCH.get();
        if (batch == null || batch.media() != MEDIA.get()) return;
        try {
            if (CakeReflection.getObjectField(starter, "mController") != batch.controller()) return;
            Object request = CakeReflection.getObjectField(starter, "mRequest");
            var intent = (Intent) CakeReflection.getObjectField(request, "intent");
            var info = (ComponentInfo) activityInfo;
            int index = batchIndex(batch);
            if (index < 0 || info == null || !batch.media().receiver.matchesUser(UserHandle.getUserHandleForUid(info.applicationInfo.uid).hashCode())) {
                batch.steps().reject();
                return;
            }
            var expected = NotificationIntents.routingCopy(batch.intents()[index]);
            if (expected.getComponent() != null && !expected.getComponent().equals(new ComponentName(info.packageName, info.name))) {
                batch.steps().reject();
                return;
            }
            expected.setComponent(new ComponentName(info.packageName, info.name));
            if (!NotificationIntents.sameResolvedFilter(expected, intent)
                    || !batch.steps().add(starter, mediaTarget(info, UserHandle.getUserHandleForUid(info.applicationInfo.uid).hashCode())))
                batch.steps().reject();
            else batch.media().built++;
        } catch (Throwable ignored) { batch.steps().reject(); }
    }

    private static int batchIndex(MediaBatch batch) { return batch.media().built < batch.intents().length ? batch.media().built : -1; }

    public static Object[] activitySenderArgs() {
        return new Object[]{THREAD, SENDER, IBinder.class, Intent.class, String.class, IBinder.class,
                String.class, int.class, int.class, int.class, Bundle.class};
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

    static Method sendInner(Class<?> owner, boolean hasThread, Object... primary) {
        try { return require(owner, "sendInner", hasThread, primary); }
        catch (NoSuchMethodError absent) {
            Object[] extended = java.util.Arrays.copyOf(primary, primary.length + 2);
            extended[primary.length] = int.class;
            extended[primary.length + 1] = int.class;
            return require(owner, "sendInner", hasThread, extended);
        }
    }

    @Override protected void onHooked() {
        if (getInstalledHandleCount() != required) unhook();
        else observing = true;
    }

    @Override protected boolean isReady() { return observing; }

    @Override protected void onUnhooked() { observing = false; }

    private void captureDerived(Object actual) {
        Entry entry = ENTRIES.get();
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

    private Object captureEntry(Chain chain, Class<?> record, int senderIndex, int fillIndex,
            boolean hasThread, boolean remoteViewTransport) throws Throwable {
        if (!observing) return chain.proceed();
        Entry next = null;
        Object[] forwarded = null;
        try {
            var args = chain.getArgs();
            Object original = args.get(senderIndex);
            if (record.isInstance(original)) {
                next = new Entry(original, Binder.getCallingUid(), Binder.getCallingPid(),
                        hasThread ? args.get(0) : null, BackgroundStartRuntime.currentEpoch());
                next.continuation = ActivityStartGateHook.takeContinuation(original, next.uid, next.pid);
            }
            int optionsIndex = args.size() - 1;
            if (args.get(optionsIndex) instanceof Bundle options && (options.containsKey(InteractionProtocol.SEND_MARKER)
                    || options.containsKey(InteractionProtocol.NULL_SEND_OPTIONS))) {
                Bundle clean = new Bundle(options);
                forwarded = args.toArray();
                forwarded[optionsIndex] = clean;
                IBinder token;
                boolean wasNull;
                try {
                    token = clean.getBinder(InteractionProtocol.SEND_MARKER);
                    wasNull = clean.getBoolean(InteractionProtocol.NULL_SEND_OPTIONS);
                } finally {
                    clean.remove(InteractionProtocol.SEND_MARKER);
                    clean.remove(InteractionProtocol.NULL_SEND_OPTIONS);
                }
                if (next != null && token != null && original instanceof IBinder sender
                        && (!remoteViewTransport || ((int) args.get(8) == 0 && (int) args.get(9) == 0))) {
                    next.authorization = HookInteractionService.claimNotification(token, sender, next.uid, next.pid,
                            (Intent) args.get(fillIndex), (String) args.get(fillIndex + 1),
                            InteractionProtocol.launchFlags(clean), remoteViewTransport);
                }
                if (wasNull && clean.isEmpty()) forwarded[optionsIndex] = null;
            }
            if (next != null && next.authorization == null && next.original instanceof IBinder sender)
                next.automatic = HookInteractionService.isAutomaticFullScreen(sender, next.uid, next.pid);
        } catch (Throwable ignored) { /* missing evidence does not change the send */ }
        Entry previous = ENTRIES.get();
        if (next == null) ENTRIES.remove();
        else ENTRIES.set(next);
        boolean success = false;
        try {
            Object result = forwarded == null ? chain.proceed() : chain.proceed(forwarded);
            success = result instanceof Integer code && code >= 0;
            return result;
        } finally {
            if (previous == null) ENTRIES.remove();
            else ENTRIES.set(previous);
            if (next != null && next.authorization != null) try { next.authorization.finish(success); }
            catch (Throwable ignored) { /* preserve the platform return or exception */ }
        }
    }

    private Object captureInner(Chain chain, boolean hasThread)
            throws Throwable {
        if (!observing) return chain.proceed();
        Dispatch next = null;
        HookInteractionService.DispatchAuthorization authorization = null;
        Media media = null;
        Continuation continuation = null;
        try {
            Object actual = chain.getThisObject();
            int uid = Binder.getCallingUid();
            int pid = Binder.getCallingPid();
            long epoch = BackgroundStartRuntime.currentEpoch();
            Object thread = hasThread ? chain.getArgs().get(0) : null;
            Entry entry = ENTRIES.get();
            // Without explicit derivation evidence a different record has no link to the outer
            // PendingIntent. Still capture the identity seen by the real sendInner itself.
            Object original = entry != null && (entry.original == actual || entry.derived == actual) && entry.uid == uid
                    && entry.pid == pid && entry.appThread == thread && entry.epoch == epoch ? entry.original : null;
            Object key = CakeReflection.getObjectField(actual, "key");
            int type = CakeReflection.getIntField(key, "type");
            next = new Dispatch(original, actual, uid, pid, thread, epoch,
                    CakeReflection.getIntField(actual, "uid"), (String) CakeReflection.getObjectField(key, "packageName"),
                    type == serviceType, type == broadcastType, type == foregroundServiceType);
            if (original != null && entry.authorization != null) authorization = entry.authorization;
            if (type == activityType && original != null && entry.continuation != null)
                continuation = new Continuation(entry.continuation);
            if (authorization == null && (type == activityType || type == serviceType || type == foregroundServiceType || type == broadcastType)) {
                var receiver = SendMediaButtonHook.takeReceiver(original == null ? actual : original,
                        (Intent) chain.getArgs().get(hasThread ? 2 : 1), uid, pid, -1);
                if (receiver != null) {
                    ComponentName component = null;
                    int count = type == broadcastType ? 1 : 0;
                    if (type != broadcastType) {
                        var lock = CakeReflection.getObjectField(CakeReflection.getObjectField(actual, "controller"), "mLock");
                        synchronized (lock) {
                            var stack = (Intent[]) CakeReflection.getObjectField(key, "allIntents");
                            var saved = (Intent) CakeReflection.getObjectField(key, "requestIntent");
                            if (saved != null && (stack == null || stack.length >= 1 && stack.length <= 32)) {
                                count = type == activityType && stack != null ? stack.length : 1;
                                component = saved.getComponent();
                            }
                        }
                    }
                    if (count > 0) media = new Media(receiver, component, type == activityType, count);
                }
            }
        } catch (Throwable ignored) { /* missing evidence does not change the send */ }
        Dispatch previous = DISPATCHES.get();
        var previousAuthorization = AUTHORIZATION.get();
        var previousMedia = MEDIA.get();
        var previousContinuation = CONTINUATION.get();
        var previousAutomatic = AUTOMATIC.get();
        Entry entry = ENTRIES.get();
        AUTOMATIC.set(next != null && next.original() != null && entry != null
                && next.original() == entry.original && entry.epoch == next.epoch() && entry.automatic);
        if (continuation == null) CONTINUATION.remove();
        else CONTINUATION.set(continuation);
        if (media == null) MEDIA.remove();
        else MEDIA.set(media);
        if (authorization == null) AUTHORIZATION.remove();
        else AUTHORIZATION.set(authorization);
        if (next == null) DISPATCHES.remove();
        else DISPATCHES.set(next);
        try {
            return chain.proceed();
        } finally {
            if (previous == null) DISPATCHES.remove();
            else DISPATCHES.set(previous);
            if (previousAuthorization == null) AUTHORIZATION.remove();
            else AUTHORIZATION.set(previousAuthorization);
            if (previousMedia == null) MEDIA.remove();
            else MEDIA.set(previousMedia);
            if (previousContinuation == null) CONTINUATION.remove();
            else CONTINUATION.set(previousContinuation);
            if (previousAutomatic == null) AUTOMATIC.remove();
            else AUTOMATIC.set(previousAutomatic);
        }
    }
}
