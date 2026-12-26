package io.github.adkimsm.cirno.hooks.android.activity;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.ActivityOptions;
import android.app.PendingIntent;
import android.content.ComponentName;
import android.content.Intent;
import android.content.IntentSender;
import android.content.pm.ActivityInfo;
import android.content.pm.ApplicationInfo;
import android.os.Build;
import android.os.Bundle;
import android.os.IBinder;
import android.os.IInterface;
import android.os.UserHandle;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.IdentityHashMap;

import io.github.adkimsm.cirno.services.ProcessIdentityAdapter;

import io.github.libxposed.api.XposedInterface.Chain;
import io.github.adkimsm.cirno.framework.HookTarget;
import io.github.adkimsm.cirno.binder.HookInteractionService;
import io.github.adkimsm.cirno.hooks.android.intent.PendingIntentDispatchHook;
import io.github.adkimsm.cirno.hooks.android.audio.SendMediaButtonHook;
import io.github.adkimsm.cirno.log.Log;
import io.github.adkimsm.cirno.reflect.CakeReflection;
import io.github.adkimsm.cirno.services.BackgroundStartGate;
import io.github.adkimsm.cirno.services.BackgroundStartRuntime;
import io.github.adkimsm.cirno.services.BackgroundStartProtection;
import io.github.adkimsm.cirno.services.ComponentStartRecovery;
import io.github.adkimsm.cirno.services.SystemActivityContinuation;
import io.github.adkimsm.cirno.services.BackgroundStartPolicy.CallerState;
import io.github.adkimsm.cirno.services.BackgroundStartPolicy.Decision;

/** Additional Activity restrictions; never overrides a platform rejection. */
public final class ActivityStartGateHook extends ComponentGateHook {
    private static final String WM = "com.android.server.wm.";
    private static final String STARTER = WM + "ActivityStarter";
    private static final String RECORD = WM + "ActivityRecord";
    private static final String SUPERVISOR = WM + "ActivityTaskSupervisor";
    private static final String PROCESS = WM + "WindowProcessController";
    private static final String TASK = WM + "Task";
    private static final String FRAGMENT = WM + "TaskFragment";
    private static final String AREA = WM + "TaskDisplayArea";
    private static final String INTERCEPTOR = WM + "ActivityStartInterceptor";
    private static final String SESSION = "android.service.voice.IVoiceInteractionSession";
    private static final String INTERACTOR = "com.android.internal.app.IVoiceInteractor";
    private static final String GRANTS = "com.android.server.uri.NeededUriGrants";
    private static final String VERDICT = WM + "BackgroundActivityStartController$BalVerdict";
    private static final String CALLER_INFO = WM + "ActivityCallerState$CallerInfo";
    private static final String REVIEW = "android.intent.action.REVIEW_PERMISSIONS";
    private static final String[] INTERCEPTS = {"interceptQuietProfileIfNeeded", "interceptSuspendedPackageIfNeeded",
            "interceptLockTaskModeViolationPackageIfNeeded", "interceptHarmfulAppIfNeeded", "interceptSuspendedByAdminPackage"};
    private final ThreadLocal<Request> requests = new ThreadLocal<>();
    private final IdentityHashMap<Object, ForwardOrigin> forwards = new IdentityHashMap<>();
    private static volatile ActivityStartGateHook active;
    private final SystemActivityContinuation<ContinuationTarget> continuations = new SystemActivityContinuation<>();
    private final SystemActivityContinuation<ContinuationTarget> unlocking = new SystemActivityContinuation<>();
    private final SystemActivityContinuation<ContinuationTarget> installerContinuations = new SystemActivityContinuation<>();
    private final IdentityHashMap<Object, PageHost> finishedPages = new IdentityHashMap<>();
    private final int sdk = Build.VERSION.SDK_INT;
    private Method permission, initial, redirect, installer, reviewSender, continuationSender, finishPage, sendResult, abortOptions, findSource, isResolverOrChild;
    private Class<?>[] sendResultTypes;
    private boolean mergedIntercepts, reorderedReview;
    private final Method[] systemIntercepts = new Method[INTERCEPTS.length + 1];
    private int aborted, started, taskToFront, deliveredToTop, activitySenderType;

    public ActivityStartGateHook(ClassLoader loader) { super(loader); }

    public void invalidateOrigins() {
        synchronized (forwards) { forwards.clear(); }
        continuations.clear();
        unlocking.clear();
        installerContinuations.clear();
        synchronized (finishedPages) { finishedPages.clear(); }
    }

    @Override protected HookTarget[] getTargets() {
        if (sdk < 31) return new HookTarget[0];
        String request = STARTER + "$Request";
        requireField(request, "caller", "android.app.IApplicationThread");
        requireField(request, "realCallingUid", int.class);
        requireField(request, "realCallingPid", int.class);
        requireField(request, "originatingPendingIntent", "com.android.server.am.PendingIntentRecord");
        requireField(request, "activityInfo", ActivityInfo.class);
        requireField(request, "intent", Intent.class);
        requireField(request, "resultTo", IBinder.class);
        requireField(request, "reason", String.class);
        requireField(STARTER, "mSupervisor", SUPERVISOR);
        requireField(STARTER, "mService", WM + "ActivityTaskManagerService");
        requireField(STARTER, "mInterceptor", INTERCEPTOR);
        requireField(STARTER, "mOptions", ActivityOptions.class);
        requireField(INTERCEPTOR, "mAInfo", ActivityInfo.class);
        requireField(INTERCEPTOR, "mIntent", Intent.class);
        requireField(RECORD, "info", ActivityInfo.class);
        requireField(RECORD, "intent", Intent.class);
        requireField(RECORD, "resultTo", RECORD);
        requireField(RECORD, "resultWho", String.class);
        requireField(RECORD, "requestCode", int.class);
        requireField(RECORD, "app", PROCESS);
        requireField(RECORD, "launchedFromUid", int.class);
        requireField(RECORD, "launchedFromPid", int.class);
        Method execute = method(STARTER, "executeRequest", int.class, request);
        Method inner = methodWithFallback(STARTER, "startActivityInner", int.class, innerCandidates(sdk));
        Method unchecked = methodWithFallback(STARTER, "startActivityUnchecked", int.class, uncheckedCandidates(sdk));
        initial = methodWithFallback(STARTER, "setInitialState", void.class, initialCandidates(sdk));
        permission = methodWithFallback(SUPERVISOR, "checkStartAnyActivityPermission", boolean.class,
                permissionArgs());
        redirect = methodWithFallback(INTERCEPTOR, "intercept", boolean.class,
                redirectCandidates(sdk));
        for (int i = 0; i < INTERCEPTS.length; i++) {
            systemIntercepts[i] = CakeReflection.findMethodExactIfExists(CakeReflection.findClass(INTERCEPTOR, classLoader), INTERCEPTS[i]);
            if (systemIntercepts[i] != null) {
                if (systemIntercepts[i].getReturnType() != boolean.class) throw new IllegalStateException("Interceptor result type");
                deopt(systemIntercepts[i]);
            } else mergedIntercepts = true;
        }
        systemIntercepts[INTERCEPTS.length] = CakeReflection.findMethodExactIfExists(CakeReflection.findClass(INTERCEPTOR, classLoader),
                sdk <= 34 ? "interceptLockedManagedProfileIfNeeded" : "interceptLockedProfileIfNeeded");
        if (sdk == 34 && systemIntercepts[INTERCEPTS.length] == null)
            systemIntercepts[INTERCEPTS.length] = CakeReflection.findMethodExactIfExists(
                    CakeReflection.findClass(INTERCEPTOR, classLoader), "interceptLockedProfileIfNeeded");
        if (systemIntercepts[INTERCEPTS.length] != null) {
            if (systemIntercepts[INTERCEPTS.length].getReturnType() != boolean.class) throw new IllegalStateException("Profile interceptor result type");
            deopt(systemIntercepts[INTERCEPTS.length]);
        } else mergedIntercepts = true;
        installer = method(STARTER, "createLaunchIntent", Intent.class, "android.content.pm.AuxiliaryResolveInfo",
                Intent.class, String.class, String.class, Bundle.class, String.class, int.class);
        continuationSender = methodWithFallback(INTERCEPTOR, "createIntentSenderForOriginalIntent", IntentSender.class,
                new Object[]{int.class, int.class}, new Object[]{int.class, int.class, int.class});
        finishPage = method(WM + "ActivityClientController", "finishActivity", boolean.class, IBinder.class, int.class, Intent.class, int.class);
        reviewSender = methodWithFallback(WM + "ActivityTaskManagerService", "getIntentSenderLocked", "android.content.IIntentSender", new Object[]{
                int.class, String.class, String.class, int.class, int.class, IBinder.class, String.class, int.class,
                Intent[].class, String[].class, int.class, Bundle.class}, new Object[]{
                int.class, int.class, int.class, int.class, int.class, Bundle.class, IBinder.class,
                String.class, String.class, String.class, Intent[].class, String[].class});
        reorderedReview = reviewSender.getParameterTypes()[1] == int.class;
        activitySenderType = CakeReflection.getStaticIntField(ActivityManager.class, "INTENT_SENDER_ACTIVITY");
        sendResult = methodWithFallback(RECORD, "sendResult", void.class, resultCandidates(sdk));
        sendResultTypes = sendResult.getParameterTypes();
        abortOptions = method(ActivityOptions.class.getName(), "abort", void.class, ActivityOptions.class);
        findSource = method(sdk == 31 ? WM + "RootWindowContainer" : RECORD, "isInAnyTask", RECORD, IBinder.class);
        isResolverOrChild = CakeReflection.findMethodExactIfExists(CakeReflection.findClass(RECORD, classLoader), "isResolverOrChildActivity");
        aborted = (int) CakeReflection.getStaticObjectField(ActivityManager.class, "START_ABORTED");
        started = (int) CakeReflection.getStaticObjectField(ActivityManager.class, "START_SUCCESS");
        taskToFront = (int) CakeReflection.getStaticObjectField(ActivityManager.class, "START_TASK_TO_FRONT");
        deliveredToTop = (int) CakeReflection.getStaticObjectField(ActivityManager.class, "START_DELIVERED_TO_TOP");
        for (Method required : new Method[]{execute, inner, unchecked, initial, permission, redirect, installer, reviewSender, continuationSender, finishPage})
            deopt(required);
        return new HookTarget[]{outer(execute, this::execute), outer(inner, this::inner)};
    }

    static Object[][] permissionArgs() {
        Object[] args = {Intent.class, ActivityInfo.class, String.class, int.class, int.class, int.class,
                String.class, String.class, boolean.class, boolean.class, PROCESS, RECORD, TASK};
        // Some ROMs append mutable AppOps redirection data; leave it owned by the platform.
        return new Object[][]{args, Arrays.copyOf(args, args.length - 1),
                append(args, SUPERVISOR + "Stub$OpCheckData")};
    }

    static Object[][] innerCandidates(int sdk) {
        if (sdk == 34) return new Object[][]{innerArgs(34), innerArgs(35)};
        if (sdk >= 37) return new Object[][]{append(innerArgs(sdk), CALLER_INFO), innerArgs(sdk)};
        return new Object[][]{innerArgs(sdk)};
    }

    static Object[] innerArgs(int sdk) {
        if (sdk == 31) return new Object[]{RECORD, RECORD, SESSION, INTERACTOR, int.class, boolean.class,
                ActivityOptions.class, TASK, boolean.class, GRANTS};
        if (sdk <= 33) return new Object[]{RECORD, RECORD, SESSION, INTERACTOR, int.class, boolean.class,
                ActivityOptions.class, TASK, FRAGMENT, boolean.class, GRANTS};
        return new Object[]{RECORD, RECORD, SESSION, INTERACTOR, int.class, ActivityOptions.class,
                TASK, FRAGMENT, sdk == 34 ? int.class : VERDICT, GRANTS, int.class};
    }

    static Object[][] uncheckedCandidates(int sdk) {
        if (sdk == 34) return new Object[][]{uncheckedArgs(34), uncheckedArgs(35), uncheckedArgs(36)};
        if (sdk >= 37) return new Object[][]{
                new Object[]{RECORD, RECORD, SESSION, INTERACTOR, int.class, ActivityOptions.class, AREA,
                        TASK, FRAGMENT, VERDICT, GRANTS, int.class, WM + "Transition", boolean.class, int.class, CALLER_INFO},
                uncheckedArgs(sdk), uncheckedArgs(36)
        };
        return new Object[][]{uncheckedArgs(sdk), uncheckedArgs(36)};
    }

    static Object[] uncheckedArgs(int sdk) {
        if (sdk >= 37) return append(innerArgs(sdk), WM + "Transition", boolean.class, int.class);
        if (sdk >= 36) return append(innerArgs(sdk), WM + "Transition", boolean.class);
        return innerArgs(sdk);
    }

    static Object[][] initialCandidates(int sdk) {
        return sdk == 36 ? new Object[][]{initialArgs(36), initialArgs(37)} : new Object[][]{initialArgs(sdk)};
    }

    static Object[] initialArgs(int sdk) {
        if (sdk == 31) return new Object[]{RECORD, ActivityOptions.class, TASK, boolean.class, int.class,
                RECORD, SESSION, INTERACTOR, boolean.class};
        if (sdk <= 33) return new Object[]{RECORD, ActivityOptions.class, TASK, FRAGMENT, boolean.class,
                int.class, RECORD, SESSION, INTERACTOR, boolean.class};
        return new Object[]{RECORD, ActivityOptions.class, TASK, FRAGMENT, int.class, RECORD, SESSION,
                INTERACTOR, sdk >= 37 ? VERDICT : int.class, int.class};
    }

    static Object[] redirectArgs(int sdk) {
        var signature = new ArrayList<>(Arrays.asList(Intent.class, android.content.pm.ResolveInfo.class,
                ActivityInfo.class, String.class, TASK));
        if (sdk >= 34) signature.add(FRAGMENT);
        signature.addAll(Arrays.asList(int.class, int.class, ActivityOptions.class));
        if (sdk >= 35) signature.add(AREA);
        if (sdk >= 36) signature.add(boolean.class);
        if (sdk >= 37) signature.add(boolean.class);
        return signature.toArray();
    }

    static Object[][] redirectCandidates(int sdk) {
        if (sdk <= 33) {
            Object[] flyme11 = append(redirectArgs(sdk), boolean.class, IBinder.class, int.class);
            return new Object[][]{flyme11, redirectArgs(sdk)};
        }
        // Flyme calls the extended entry directly; its ten-argument overload is only a wrapper.
        Object[] flyme = append(redirectArgs(37), IBinder.class, int.class, RECORD);
        if (sdk == 34) return new Object[][]{flyme, redirectArgs(34), redirectArgs(35)};
        if (sdk == 35) {
            Object[] flyme14 = append(redirectArgs(36), IBinder.class, int.class, RECORD);
            return new Object[][]{flyme, flyme14, redirectArgs(35), redirectArgs(36)};
        }
        if (sdk >= 37) return new Object[][]{flyme, redirectArgs(sdk), redirectArgs(36)};
        return new Object[][]{flyme, redirectArgs(sdk)};
    }

    static Object[][] resultCandidates(int sdk) {
        Object[] legacy = {int.class, String.class, int.class, int.class, Intent.class, GRANTS};
        Object[] token = {int.class, String.class, int.class, int.class, Intent.class, IBinder.class, GRANTS};
        if (sdk == 34) return new Object[][]{legacy, append(legacy, boolean.class), token, append(token, boolean.class)};
        if (sdk >= 37) return new Object[][]{
                append(token, CALLER_INFO), append(token, boolean.class, CALLER_INFO),
                token, append(token, boolean.class)
        };
        Object[] args = sdk >= 35 ? token : legacy;
        return new Object[][]{args, append(args, boolean.class)};
    }

    static Object[] canceledResultArgs(Class<?>[] types, String who, int code) {
        Object[] args = new Object[types.length];
        args[0] = -1;
        args[1] = who;
        args[2] = code;
        args[3] = Activity.RESULT_CANCELED;
        for (int i = 4; i < types.length; i++) {
            if (types[i] == boolean.class) args[i] = false;
        }
        return args;
    }

    private static Object[] append(Object[] first, Object... rest) {
        Object[] result = Arrays.copyOf(first, first.length + rest.length);
        System.arraycopy(rest, 0, result, first.length, rest.length);
        return result;
    }

    @Override protected void onHooked() {
        if (getInstalledHandleCount() != 2) { unhook(); return; }
        var boundaries = new ArrayList<Boundary>();
        boundaries.add(new Boundary(permission, this::permission, false));
        boundaries.add(new Boundary(redirect, this::redirect, false));
        for (int i = 0; i < systemIntercepts.length; i++) {
            if (systemIntercepts[i] == null) continue;
            int branch = i;
            boundaries.add(new Boundary(systemIntercepts[i], chain -> systemIntercept(chain, branch), false));
        }
        boundaries.add(new Boundary(installer, this::installer, false));
        boundaries.add(new Boundary(reviewSender, this::reviewSender, false));
        boundaries.add(new Boundary(continuationSender, this::continuationSender, false));
        boundaries.add(new Boundary(finishPage, this::finishPage, false));
        boundaries.add(new Boundary(initial, this::initial, true));
        installInner(boundaries.toArray(new Boundary[0]));
        if (isOperational()) active = this;
    }

    private Object execute(Chain chain) throws Throwable {
        if (!isOperational()) return chain.proceed();
        Request next = null;
        try {
            Object starter = chain.getThisObject();
            Object request = chain.getArgs().get(0);
            Object pi = CakeReflection.getObjectField(request, "originatingPendingIntent");
            next = new Request(starter, CakeReflection.getObjectField(starter, "mSupervisor"),
                    (Intent) CakeReflection.getObjectField(request, "intent"),
                    (ActivityInfo) CakeReflection.getObjectField(request, "activityInfo"),
                    CakeReflection.getIntField(request, "realCallingUid"),
                    CakeReflection.getIntField(request, "realCallingPid"),
                    CakeReflection.getObjectField(request, "caller"), pi,
                    (IBinder) CakeReflection.getObjectField(request, "resultTo"),
                    (String) CakeReflection.getObjectField(request, "reason"));
            next.dispatchAuthorization = pi == null ? null : PendingIntentDispatchHook.authorization(pi);
        } catch (Throwable ignored) { /* delegate when request shape is unknown */ }
        Request previous = requests.get();
        if (next == null) requests.remove();
        else requests.set(next);
        boolean delivered = false;
        try {
            Object result = chain.proceed();
            if (next != null) next.success = result instanceof Integer code
                    && (code == started || code == taskToFront || code == deliveredToTop);
            if (next != null && next.success && next.finalAuthorized && next.authorization != null) {
                try {
                    next.authorization.deliveredActivity(next.finalInfo, next.finalIntent);
                    delivered = true;
                }
                catch (Throwable ignored) { /* observation failure cannot replace the platform result */ }
            }
            return result;
        } finally {
            if (next != null && next.mediaPi != null) try {
                PendingIntentDispatchHook.finishMediaActivity(next.mediaPi, next, next.success && next.finalMedia);
            } catch (Throwable ignored) { /* keep the platform result */ }
            if (next != null && next.forwardRecord != null && !next.success)
                synchronized (forwards) { forwards.remove(next.forwardRecord); }
            if (next != null && next.continuationPage != null && !next.success) {
                continuations.removePage(next.continuationPage);
                installerContinuations.removePage(next.continuationPage);
            }
            if (next != null && next.recovery != null && !next.success) {
                try { ComponentStartRecovery.cancel(next.recovery); }
                catch (Throwable ignored) { /* preserve original platform failure */ }
            }
            if (!delivered && next != null && next.dispatchAuthorization != null) {
                try { next.dispatchAuthorization.rejectActivity(); }
                catch (Throwable ignored) { /* keep original failure and cleanup */ }
            }
            if (previous == null) requests.remove();
            else requests.set(previous);
        }
    }

    private Object permission(Chain chain) throws Throwable {
        Object result = chain.proceed();
        Request request = requests.get();
        if (request == null || request.checked || request.supervisor != chain.getThisObject()) return result;
        try {
            var args = chain.getArgs();
            if (args.get(0) != request.intent || args.get(1) != request.info) return result;
            request.checked = true; // Android 16's later creator check is not this primary check.
            if (!Boolean.TRUE.equals(result)) return result;
            request.platformAllowed = true;
            var authorization = request.dispatchAuthorization;
            if (authorization != null && authorization.takeActivity(request.info, request.intent)) {
                request.authorization = authorization;
            }
            int pid = (int) args.get(4);
            int uid = (int) args.get(5);
            request.caller = caller(request, args.get(10), uid, pid);
            if (request.pi == null && request.caller == CallerState.UNKNOWN)
                request.resolverSource = isVisibleSystemResolver(request);
            if (request.caller == CallerState.FOREGROUND && request.info != null && "android".equals(request.info.packageName)
                    && isProfileForwarder(request.info.name) && request.thread != null && request.uid == uid && request.pid == pid)
                request.forwardOrigin = new ForwardOrigin(args.get(10), uid, pid, request.thread,
                        BackgroundStartRuntime.currentEpoch(), android.os.SystemClock.elapsedRealtime() + 120_000L);
            if (request.pi == null && request.authorization == null)
                request.media = SendMediaButtonHook.takeActivity(request.info, request.intent, request.uid, request.pid);
            if (request.pi == null && request.authorization == null)
                request.voice = SendMediaButtonHook.takeVoice(request.info, request.intent, request.uid, request.pid);
            var dispatch = PendingIntentDispatchHook.current();
            if (request.pi != null && dispatch != null && dispatch.matches(request.pi)) {
                request.mediaPi = PendingIntentDispatchHook.claimMediaActivity(dispatch, request.starter, request, request.info, request.intent,
                        userId(request.info)) ? dispatch : null;
                request.continuation = PendingIntentDispatchHook.takeContinuation(dispatch, request.info, request.intent);
            }
            if (enforcing() && request.info != null && decide(request.info, request.caller,
                    request.authorization != null || request.media != null || request.mediaPi != null || request.voice != null || request.continuation != null)) return false;
        } catch (Throwable ignored) { /* keep the platform permission result */ }
        return result;
    }

    private CallerState caller(Request request, Object process, int uid, int pid) throws ReflectiveOperationException {
        if (request.pi != null) {
            var send = PendingIntentDispatchHook.current();
            if (send == null || !send.matches(request.pi) || send.uid() != request.uid
                    || (request.pid > 0 && send.pid() != request.pid)) return CallerState.UNKNOWN;
            if (PendingIntentDispatchHook.automatic(send)) return CallerState.BACKGROUND;
            Object service = CakeReflection.getObjectField(request.starter, "mService");
            Object sender = CakeReflection.callMethod(service, "getProcessController", send.pid(), send.uid());
            return ComponentCaller.fromWindowProcess(sender, send.uid(), send.pid(), send.appThread(), null);
        }
        if (request.thread == null) {
            Object service = CakeReflection.getObjectField(request.starter, "mService");
            if ("startActivityAsCaller".equals(request.reason) && request.source != null) {
                Object root = sdk == 31 ? CakeReflection.getObjectField(request.starter, "mRootWindowContainer") : null;
                Object source = findSource.invoke(root, request.source);
                return forwardingCaller(source, request.uid, request.pid, service);
            }
            return LauncherShortcutHook.caller(request.starter, request.intent, request.info, service);
        }
        if (request.uid != uid || request.pid != pid) return CallerState.UNKNOWN;
        Object root = sdk == 31 ? CakeReflection.getObjectField(request.starter, "mRootWindowContainer") : null;
        Object source = request.source == null ? null : findSource.invoke(root, request.source);
        return ComponentCaller.fromWindowProcess(process, uid, pid, request.thread, source);
    }

    /** A framework cross-profile forward retains only the still-visible real app origin. */
    private CallerState forwardingCaller(Object source, int uid, int pid, Object atm) {
        if (source == null || uid != android.os.Process.SYSTEM_UID || pid <= 0
                || CakeReflection.getBooleanField(source, "finishing")) return CallerState.UNKNOWN;
        var info = (ActivityInfo) CakeReflection.getObjectField(source, "info");
        if (info == null || info.applicationInfo == null || !"android".equals(info.packageName)
                || info.applicationInfo.uid != android.os.Process.SYSTEM_UID
                || !isProfileForwarder(info.name) || !"system".equals(info.processName)
                || (info.applicationInfo.flags & ApplicationInfo.FLAG_SYSTEM) == 0) return CallerState.UNKNOWN;
        Object host = CakeReflection.getObjectField(source, "app");
        if (host == null || CakeReflection.getIntField(host, "mUid") != uid
                || ProcessIdentityAdapter.pid(host) != pid
                || !(ProcessIdentityAdapter.thread(host) instanceof IInterface thread)
                || !thread.asBinder().isBinderAlive()) return CallerState.UNKNOWN;
        ForwardOrigin saved;
        synchronized (forwards) { saved = forwards.remove(source); }
        if (saved == null || saved.epoch() != BackgroundStartRuntime.currentEpoch()
                || android.os.SystemClock.elapsedRealtime() >= saved.expiresAt()
                || CakeReflection.getIntField(source, "launchedFromUid") != saved.uid()
                || CakeReflection.getIntField(source, "launchedFromPid") != saved.pid()) return CallerState.UNKNOWN;
        Object origin = CakeReflection.callMethod(atm, "getProcessController", saved.pid(), saved.uid());
        if (origin != saved.process()) return CallerState.UNKNOWN;
        var state = ComponentCaller.fromWindowProcess(origin, saved.uid(), saved.pid(), saved.thread(), null);
        // An automatic forward of a background origin does not acquire user authority.
        return state == CallerState.FOREGROUND ? state : CallerState.UNKNOWN;
    }

    static boolean isProfileForwarder(String name) {
        return "com.android.internal.app.ForwardIntentToParent".equals(name)
                || "com.android.internal.app.ForwardIntentToManagedProfile".equals(name);
    }

    /** Pre-thaws a frozen target chosen from a visible system chooser/resolver without extra Xposed scopes. */
    private boolean isVisibleSystemResolver(Request request) {
        if (request.source == null || request.uid < 0 || request.pid <= 0) return false;
        try {
            Object root = sdk == 31 ? CakeReflection.getObjectField(request.starter, "mRootWindowContainer") : null;
            Object source = findSource.invoke(root, request.source);
            if (source == null || !matchesPage(source, request.uid, request.pid)) return false;
            ActivityInfo info = (ActivityInfo) CakeReflection.getObjectField(source, "info");
            if (info == null || info.applicationInfo == null
                    || (info.applicationInfo.flags & (ApplicationInfo.FLAG_SYSTEM | ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) == 0)
                return false;
            return (isResolverOrChild != null && Boolean.TRUE.equals(isResolverOrChild.invoke(source)))
                    || ("android".equals(info.packageName) && (isProfileForwarder(info.name)
                            || "com.android.internal.app.IntentForwarderActivity".equals(info.name)));
        } catch (Throwable ignored) {
            return false;
        }
    }

    private Object redirect(Chain chain) throws Throwable {
        Request request = requests.get();
        if (request == null || !request.platformAllowed) return chain.proceed();
        Object interceptor = chain.getThisObject();
        boolean matched = false;
        try {
            matched = interceptor == CakeReflection.getObjectField(request.starter, "mInterceptor")
                    && chain.getArgs().get(0) == request.intent && chain.getArgs().get(2) == request.info;
        } catch (Throwable ignored) { /* no redirect evidence */ }
        if (!matched) return chain.proceed();
        request.intercepting = interceptor;
        Object result;
        try { result = chain.proceed(); }
        finally { request.intercepting = null; }
        try {
            request.afterIntercept = true;
            if (Boolean.TRUE.equals(result)) {
                request.replacementIntent = (Intent) CakeReflection.getObjectField(interceptor, "mIntent");
                request.replacementInfo = (ActivityInfo) CakeReflection.getObjectField(interceptor, "mAInfo");
                if (mergedIntercepts && systemDestination(request.replacementInfo, request.replacementIntent)
                        && (("android".equals(request.replacementInfo.packageName)
                        && knownSystemPage(request.replacementInfo.name, null))
                        || "android.app.action.CONFIRM_DEVICE_CREDENTIAL_WITH_USER".equals(request.replacementIntent.getAction())
                        && request.replacementInfo.packageName.equals(request.replacementIntent.getPackage()))) {
                    request.systemIntent = request.replacementIntent;
                    request.systemInfo = request.replacementInfo;
                }
            }
        } catch (Throwable ignored) { /* no resolved redirect evidence */ }
        return result;
    }

    private Object systemIntercept(Chain chain, int branch) throws Throwable {
        Object result = chain.proceed();
        Request request = requests.get();
        if (!Boolean.TRUE.equals(result) || request == null || request.intercepting != chain.getThisObject()) return result;
        try {
            var intent = (Intent) CakeReflection.getObjectField(chain.getThisObject(), "mIntent");
            var info = (ActivityInfo) CakeReflection.getObjectField(chain.getThisObject(), "mAInfo");
            String name = switch (branch) {
                case 0 -> "UnlaunchableAppActivity";
                case 1 -> "SuspendedAppActivity"; // Admin support has its own exact interception branch.
                case 2 -> "BlockedAppActivity";
                case 3 -> "HarmfulAppWarningActivity";
                default -> null;
            };
            if (systemDestination(info, intent) && ((name != null && "android".equals(info.packageName)
                    && ("com.android.internal.app." + name).equals(info.name))
                    || branch == 4
                    || (branch == INTERCEPTS.length && "android.app.action.CONFIRM_DEVICE_CREDENTIAL_WITH_USER".equals(intent.getAction())
                            && info.packageName.equals(intent.getPackage())))) {
                request.systemIntent = intent;
                request.systemInfo = info;
            }
        } catch (Throwable ignored) { /* no known system dialog */ }
        return result;
    }

    static boolean knownSystemPage(String name, String action) {
        return "com.android.internal.app.UnlaunchableAppActivity".equals(name)
                || "com.android.internal.app.SuspendedAppActivity".equals(name)
                || "com.android.internal.app.BlockedAppActivity".equals(name)
                || "com.android.internal.app.HarmfulAppWarningActivity".equals(name)
                || "android.app.action.CONFIRM_DEVICE_CREDENTIAL_WITH_USER".equals(action);
    }

    private Object installer(Chain chain) throws Throwable {
        Object result = chain.proceed();
        Request request = requests.get();
        if (request != null && request.afterIntercept && request.starter == chain.getThisObject()
                && result instanceof Intent intent && chain.getArgs().get(0) != null) {
            request.installerIntent = intent;
            try { request.installerUser = (int) chain.getArgs().get(6); }
            catch (Throwable ignored) { /* no installer continuation */ }
        }
        return result;
    }

    private Object reviewSender(Chain chain) throws Throwable {
        Object result = chain.proceed();
        Request request = requests.get();
        if (request == null || !request.afterIntercept || request.intercepting != null || !(result instanceof IInterface sender))
            return result;
        try {
            var args = chain.getArgs();
            var intent = request.replacementIntent == null ? request.intent : request.replacementIntent;
            var info = request.replacementInfo == null ? request.info : request.replacementInfo;
            if (info != null && chain.getThisObject() == CakeReflection.getObjectField(request.starter, "mService")
                    && (int) args.get(0) == activitySenderType && args.get(reorderedReview ? 10 : 8) instanceof Intent[] stack
                    && stack.length == 1 && stack[0] == intent && args.get(reorderedReview ? 6 : 5) == null
                    && (int) args.get(reorderedReview ? 3 : 7) == 0
                    && (int) args.get(reorderedReview ? 4 : 10) == (PendingIntent.FLAG_CANCEL_CURRENT | PendingIntent.FLAG_ONE_SHOT)) {
                request.reviewToken = sender.asBinder();
                request.reviewPackage = info.packageName;
                request.continuationToken = sender.asBinder();
            }
        } catch (Throwable ignored) { /* uncorrelated sender */ }
        return result;
    }

    private Object continuationSender(Chain chain) throws Throwable {
        Object result = chain.proceed();
        var request = requests.get();
        if (request != null && request.intercepting == chain.getThisObject() && result instanceof IntentSender sender) try {
            Object target = CakeReflection.callMethod(sender, "getTarget");
            if (target instanceof IInterface binder) request.continuationToken = binder.asBinder();
        } catch (Throwable ignored) { /* no exact platform continuation */ }
        return result;
    }

    /** Called before PI identity is cleared. A known page never grants its host's other sends. */
    public static ContinuationTarget takeContinuation(Object sender, int uid, int pid) {
        var hook = active;
        if (hook == null || !hook.isOperational() || uid < 0 || pid <= 0) return null;
        try {
            if (hook.continuations.contains(sender, BackgroundStartRuntime.currentEpoch(), android.os.SystemClock.elapsedRealtime())) {
                Object atm = CakeReflection.getObjectField(io.github.adkimsm.cirno.services.ActivityManagerService.getInstance(), "mActivityTaskManager");
                synchronized (CakeReflection.getObjectField(atm, "mGlobalLock")) {
                    var target = hook.continuations.take(sender, BackgroundStartRuntime.currentEpoch(), android.os.SystemClock.elapsedRealtime(),
                            page -> matchesPage(page, uid, pid));
                    if (target != null) return target;
                }
            }
            if (hook.installerContinuations.contains(sender, BackgroundStartRuntime.currentEpoch(), android.os.SystemClock.elapsedRealtime())) {
                Object atm = CakeReflection.getObjectField(io.github.adkimsm.cirno.services.ActivityManagerService.getInstance(), "mActivityTaskManager");
                synchronized (CakeReflection.getObjectField(atm, "mGlobalLock")) {
                    var installer = hook.installerContinuations.take(sender, BackgroundStartRuntime.currentEpoch(), android.os.SystemClock.elapsedRealtime(),
                            page -> matchesPageProcess(page, uid, pid));
                    if (installer != null) return installer;
                }
            }
            if (uid == android.os.Process.SYSTEM_UID && pid == android.os.Process.myPid()) {
                // This entry exists only after the exact quiet-profile dialog requested its
                // platform continuation. Unlocking is checked outside the ATMS lock.
                var target = hook.unlocking.peek(sender, BackgroundStartRuntime.currentEpoch(), android.os.SystemClock.elapsedRealtime(), page -> true);
                if (target != null) {
                    Object ams = io.github.adkimsm.cirno.services.ActivityManagerService.getInstance();
                    Object controller = CakeReflection.getObjectField(ams, "mUserController");
                    int flags = CakeReflection.getStaticIntField(ActivityManager.class, "FLAG_AND_UNLOCKED");
                    if ((boolean) CakeReflection.callMethod(controller, "isUserRunning", target.user(), flags))
                        return hook.unlocking.take(sender, BackgroundStartRuntime.currentEpoch(), android.os.SystemClock.elapsedRealtime(), page -> true);
                }
            }
        } catch (Throwable ignored) { return null; }
        return null;
    }

    private static boolean matchesPage(Object page, int uid, int pid) {
        if (CakeReflection.getBooleanField(page, "finishing") || !(boolean) CakeReflection.callMethod(page, "isVisible")) return false;
        return matchesPageProcess(page, uid, pid);
    }

    private static boolean matchesPageProcess(Object page, int uid, int pid) {
        var host = CakeReflection.getObjectField(page, "app");
        return host != null && CakeReflection.getIntField(host, "mUid") == uid
                && ProcessIdentityAdapter.pid(host) == pid
                && ProcessIdentityAdapter.thread(host) instanceof IInterface thread && thread.asBinder().isBinderAlive();
    }

    private record PageHost(Object process, IBinder thread, int uid, int pid, long epoch, long expiresAt) {
        boolean matches(int uid, int pid) {
            return this.uid == uid && this.pid == pid && epoch == BackgroundStartRuntime.currentEpoch()
                    && android.os.SystemClock.elapsedRealtime() < expiresAt && thread.isBinderAlive()
                    && ProcessIdentityAdapter.pid(process) == pid
                    && ProcessIdentityAdapter.thread(process) instanceof IInterface current && current.asBinder() == thread;
        }
    }

    private Object finishPage(Chain chain) throws Throwable {
        if (!isOperational() || continuations.isEmpty(BackgroundStartRuntime.currentEpoch(), android.os.SystemClock.elapsedRealtime()))
            return chain.proceed();
        Object page = null;
        PageHost captured = null;
        if (isOperational()) try {
            Object controller = chain.getThisObject();
            synchronized (CakeReflection.getObjectField(controller, "mGlobalLock")) {
                Object root = sdk == 31 ? CakeReflection.getObjectField(CakeReflection.getObjectField(controller, "mService"), "mRootWindowContainer") : null;
                page = findSource.invoke(root, chain.getArgs().get(0));
                var info = page == null ? null : (ActivityInfo) CakeReflection.getObjectField(page, "info");
                int uid = android.os.Binder.getCallingUid(), pid = android.os.Binder.getCallingPid();
                if (info != null && "android".equals(info.packageName)
                        && "com.android.internal.app.UnlaunchableAppActivity".equals(info.name)
                        && continuations.containsPage(page, BackgroundStartRuntime.currentEpoch(), android.os.SystemClock.elapsedRealtime())
                        && matchesPageProcess(page, uid, pid)) {
                    Object host = CakeReflection.getObjectField(page, "app");
                    captured = new PageHost(host, ((IInterface) ProcessIdentityAdapter.thread(host)).asBinder(), uid, pid,
                            BackgroundStartRuntime.currentEpoch(), android.os.SystemClock.elapsedRealtime() + 5_000L);
                }
            }
        } catch (Throwable ignored) { /* no deferred page identity */ }
        Object result = chain.proceed();
        if (captured != null && Boolean.TRUE.equals(result)) try {
            synchronized (finishedPages) {
                long now = android.os.SystemClock.elapsedRealtime();
                finishedPages.values().removeIf(value -> value.epoch() != BackgroundStartRuntime.currentEpoch() || now >= value.expiresAt());
                if (isOperational() && finishedPages.size() < 256) finishedPages.put(page, captured);
            }
        } catch (Throwable ignored) { /* retain original finish result */ }
        return result;
    }

    public static boolean prepareQuietContinuation(IntentSender sender, int uid, int pid, int user) {
        var hook = active;
        if (hook == null || !hook.isOperational() || sender == null) return false;
        try {
            var binder = (IInterface) CakeReflection.callMethod(sender, "getTarget");
            if (!hook.continuations.contains(binder.asBinder(), BackgroundStartRuntime.currentEpoch(), android.os.SystemClock.elapsedRealtime())) return false;
            Object ams = io.github.adkimsm.cirno.services.ActivityManagerService.getInstance();
            Object atm = CakeReflection.getObjectField(ams, "mActivityTaskManager");
            synchronized (CakeReflection.getObjectField(atm, "mGlobalLock")) {
                Object token = binder.asBinder();
                var target = hook.continuations.take(token, BackgroundStartRuntime.currentEpoch(), android.os.SystemClock.elapsedRealtime(), page -> {
                    var info = (ActivityInfo) CakeReflection.getObjectField(page, "info");
                    if (info == null || !"android".equals(info.packageName)
                            || !"com.android.internal.app.UnlaunchableAppActivity".equals(info.name)) return false;
                    if (matchesPageProcess(page, uid, pid)) return true;
                    synchronized (hook.finishedPages) {
                        var finished = hook.finishedPages.remove(page);
                        return finished != null && finished.matches(uid, pid);
                    }
                });
                if (target != null && target.user() == user)
                    return hook.unlocking.put(token, token, target, BackgroundStartRuntime.currentEpoch(), android.os.SystemClock.elapsedRealtime());
            }
        } catch (Throwable ignored) { /* no matched quiet-profile continuation */ }
        return false;
    }

    public static void cancelQuietContinuation(IntentSender sender) {
        var hook = active;
        if (hook != null && sender != null) try {
            var binder = (IInterface) CakeReflection.callMethod(sender, "getTarget");
            hook.unlocking.removePage(binder.asBinder());
        } catch (Throwable ignored) { /* already invalid */ }
    }

    public record ContinuationTarget(String pkg, String name, int uid, int user, long version, Intent intent) {
        public boolean matches(ActivityInfo info, Intent actual) {
            return info != null && info.applicationInfo != null && info.applicationInfo.uid >= 0 && user == userId(info)
                    && uid == info.applicationInfo.uid && pkg.equals(info.packageName) && name.equals(info.name)
                    && version == CakeReflection.getLongField(info.applicationInfo, "longVersionCode")
                    && io.github.adkimsm.cirno.binder.NotificationIntents.sameResolvedFilter(intent.getComponent() == null
                            ? new Intent(intent).setComponent(actual == null ? null : actual.getComponent()) : intent, actual);
        }

        public ContinuationTarget bind(ActivityInfo info, Intent actual) {
            return !matches(info, actual) ? null : new ContinuationTarget(info.packageName, info.name, info.applicationInfo.uid,
                    user, CakeReflection.getLongField(info.applicationInfo, "longVersionCode"),
                    io.github.adkimsm.cirno.binder.NotificationIntents.routingCopy(actual));
        }
    }

    private void rememberInstaller(Request request, Object page, Intent intent) {
        if (request.installerUser < 0 || request.info == null || request.info.applicationInfo == null
                || "android".equals(request.info.packageName)) return;
        try {
            String key = (String) CakeReflection.getStaticObjectField(Intent.class, "EXTRA_INSTANT_APP_SUCCESS");
            Object extra = intent.getParcelableExtra(key);
            if (!(extra instanceof IntentSender sender) || !(CakeReflection.callMethod(sender, "getTarget") instanceof IInterface binder)) return;
            Object token = binder.asBinder();
            Object piKey = CakeReflection.getObjectField(token, "key");
            int required = PendingIntent.FLAG_ONE_SHOT | PendingIntent.FLAG_IMMUTABLE;
            if (CakeReflection.getIntField(piKey, "type") != activitySenderType || CakeReflection.getIntField(piKey, "userId") != request.installerUser
                    || (CakeReflection.getIntField(piKey, "flags") & required) != required)
                return;
            Intent original = (Intent) CakeReflection.getObjectField(piKey, "requestIntent");
            Intent routing = io.github.adkimsm.cirno.binder.NotificationIntents.routingCopy(original)
                    .setComponent(new ComponentName(request.info.packageName, request.info.name));
            var target = new ContinuationTarget(request.info.packageName, request.info.name, request.info.applicationInfo.uid,
                    request.installerUser, CakeReflection.getLongField(request.info.applicationInfo, "longVersionCode"), routing);
            if (installerContinuations.put(token, page, target, BackgroundStartRuntime.currentEpoch(), android.os.SystemClock.elapsedRealtime()))
                request.continuationPage = page;
        } catch (Throwable ignored) { /* installer without a known success PI does not authorize a later app */ }
    }

    private void rememberContinuation(Request request, Object page) {
        ActivityInfo info = request.info;
        if (request.continuationToken == null || info == null || info.applicationInfo == null || request.intent == null) return;
        Intent intent = io.github.adkimsm.cirno.binder.NotificationIntents.routingCopy(request.intent);
        intent.setComponent(new ComponentName(info.packageName, info.name));
        var target = new ContinuationTarget(info.packageName, info.name, info.applicationInfo.uid, userId(info),
                CakeReflection.getLongField(info.applicationInfo, "longVersionCode"), intent);
        if (continuations.put(request.continuationToken, page, target, BackgroundStartRuntime.currentEpoch(), android.os.SystemClock.elapsedRealtime()))
            request.continuationPage = page;
    }

    private static boolean systemDestination(ActivityInfo info, Intent intent) {
        return info != null && info.applicationInfo != null && intent != null && info.packageName != null && info.name != null
                && (info.applicationInfo.flags & (ApplicationInfo.FLAG_SYSTEM | ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0
                && new ComponentName(info.packageName, info.name).equals(intent.getComponent());
    }

    private static boolean systemPage(Request request, ActivityInfo info, Intent intent) {
        if (!systemDestination(info, intent)) return false;
        if (intent == request.systemIntent && info == request.systemInfo) return true;
        if (intent == request.installerIntent) return true;
        try {
            if (request.reviewToken != null && intent != request.intent && intent != request.replacementIntent
                    && REVIEW.equals(intent.getAction()) && request.reviewPackage.equals(intent.getStringExtra(Intent.EXTRA_PACKAGE_NAME))
                    && intent.getParcelableExtra(Intent.EXTRA_INTENT) instanceof IntentSender sender) {
                return CakeReflection.callMethod(sender, "getTarget") instanceof IInterface target
                        && target.asBinder() == request.reviewToken;
            }
        } catch (RuntimeException | LinkageError ignored) { /* not a matched permission review */ }
        return false;
    }

    private Object inner(Chain chain) throws Throwable {
        Request request = requests.get();
        if (request == null || request.starter != chain.getThisObject()
                || (!enforcing() && !request.needsFinalCheck()))
            return chain.proceed();
        Object old = request.inner;
        try { request.inner = chain.getArgs().get(0); }
        catch (Throwable ignored) { return chain.proceed(); }
        try {
            return withRefusal(chain, request, () -> {
                cleanup(request.inner, request.starter);
                return aborted;
            });
        } finally {
            request.inner = old;
        }
    }

    private Object initial(Chain chain) throws Throwable {
        Object result = chain.proceed();
        Request request = requests.get();
        if (request == null || !request.checked || request.starter != chain.getThisObject()
                || (!enforcing() && !request.needsFinalCheck()))
            return result;
        boolean denied = false;
        try {
            Object record = chain.getArgs().get(0);
            if (request.inner == null || request.inner != record) return result;
            ActivityInfo info = (ActivityInfo) CakeReflection.getObjectField(record, "info");
            Intent intent = (Intent) CakeReflection.getObjectField(record, "intent");
            if (request.authorization != null) {
                request.finalAuthorized = request.authorization.matchesActivity(info, intent);
                request.finalInfo = info;
                request.finalIntent = intent;
                if (!request.finalAuthorized) request.authorization = null;
            }
            boolean system = systemPage(request, info, intent);
            if (system) rememberContinuation(request, record);
            if (system && intent == request.installerIntent) rememberInstaller(request, record, intent);
            boolean media = request.media != null && request.media.matches(info, intent)
                    || PendingIntentDispatchHook.matchesMediaActivity(request.mediaPi, request, info, intent, userId(info))
                    || request.voice != null && request.voice.matches(info, intent);
            request.finalMedia = media;
            boolean continuation = request.continuation != null && request.continuation.matches(info, intent);
            boolean foreground = sameTarget(request.info, info) && request.caller == CallerState.FOREGROUND;
            if (foreground && request.forwardOrigin != null && isProfileForwarder(info.name)) {
                long now = android.os.SystemClock.elapsedRealtime();
                synchronized (forwards) {
                    forwards.values().removeIf(value -> value.epoch() != BackgroundStartRuntime.currentEpoch() || value.expiresAt() <= now);
                    if (forwards.size() < 256) {
                        forwards.put(record, request.forwardOrigin);
                        request.forwardRecord = record;
                    }
                }
            }
            CallerState finalCaller = sameTarget(request.info, info) ? request.caller
                    : request.caller == CallerState.FOREGROUND ? CallerState.BACKGROUND : request.caller;
            boolean resolver = sameTarget(request.info, info) && request.resolverSource;
            if (enforcing()) denied = decide(info, finalCaller, request.authorization != null || media || system || continuation);
            if (!denied && request.recovery == null && (media || system || foreground || continuation || resolver))
                request.recovery = ComponentStartRecovery.request(info, media
                        ? BackgroundStartProtection.Kind.MEDIA : BackgroundStartProtection.Kind.ACTIVITY);
        } catch (Throwable ignored) { /* unknown final target */ }
        if (denied) throw new Refusal(request);
        return result;
    }

    private static boolean sameTarget(ActivityInfo original, ActivityInfo actual) {
        return original != null && actual != null && original.applicationInfo != null && actual.applicationInfo != null
                && original.applicationInfo.uid == actual.applicationInfo.uid
                && java.util.Objects.equals(original.packageName, actual.packageName)
                && java.util.Objects.equals(original.name, actual.name);
    }

    private static boolean decide(ActivityInfo info, CallerState caller, boolean authorized) {
        if (info == null || info.applicationInfo == null || info.applicationInfo.uid < 0
                || caller == CallerState.UNKNOWN) return false;
        return BackgroundStartGate.evaluate(info.packageName, userId(info), info.applicationInfo.uid, caller, authorized)
                .decision() == Decision.BLOCK;
    }

    private static int userId(ActivityInfo info) {
        return info == null || info.applicationInfo == null || info.applicationInfo.uid < 0 ? -1
                : UserHandle.getUserHandleForUid(info.applicationInfo.uid).hashCode();
    }

    private void cleanup(Object record, Object starter) {
        try {
            Object receiver = CakeReflection.getObjectField(record, "resultTo");
            if (receiver != null) {
                String who = (String) CakeReflection.getObjectField(record, "resultWho");
                int code = CakeReflection.getIntField(record, "requestCode");
                CakeReflection.setObjectField(record, "resultTo", null);
                sendResult.invoke(receiver, canceledResultArgs(sendResultTypes, who, code));
            }
        } catch (Throwable e) {
            Log.w("Activity refusal result cleanup failed", e);
        } finally {
            try {
                abortOptions.invoke(null, CakeReflection.getObjectField(starter, "mOptions"));
            } catch (Throwable e) { Log.w("Activity refusal options cleanup failed", e); }
        }
    }

    private static final class Request {
        final Object starter, supervisor, thread, pi;
        final Intent intent;
        final ActivityInfo info;
        ActivityInfo finalInfo;
        Intent finalIntent;
        final int uid, pid;
        final IBinder source;
        final String reason;
        CallerState caller = CallerState.UNKNOWN;
        HookInteractionService.DispatchAuthorization authorization;
        HookInteractionService.DispatchAuthorization dispatchAuthorization;
        SendMediaButtonHook.MediaActivity media;
        SendMediaButtonHook.MediaVoice voice;
        PendingIntentDispatchHook.Dispatch mediaPi;
        ContinuationTarget continuation;
        Object inner, intercepting;
        Intent replacementIntent, systemIntent, installerIntent;
        ActivityInfo replacementInfo, systemInfo;
        IBinder reviewToken;
        IBinder continuationToken;
        Object continuationPage;
        int installerUser = -1;
        String reviewPackage;
        boolean checked, platformAllowed, afterIntercept, finalAuthorized;
        boolean success, finalMedia, resolverSource;
        BackgroundStartProtection.Lease recovery;
        ForwardOrigin forwardOrigin;
        Object forwardRecord;

        boolean needsFinalCheck() {
            return authorization != null || media != null || mediaPi != null || voice != null || caller == CallerState.FOREGROUND
                    || resolverSource || systemIntent != null || installerIntent != null || reviewToken != null || continuation != null;
        }

        Request(Object starter, Object supervisor, Intent intent, ActivityInfo info, int uid, int pid,
                Object thread, Object pi, IBinder source, String reason) {
            this.starter = starter;
            this.supervisor = supervisor;
            this.intent = intent;
            this.info = info;
            this.uid = uid;
            this.pid = pid;
            this.thread = thread;
            this.pi = pi;
            this.source = source;
            this.reason = reason;
        }
    }

    private record ForwardOrigin(Object process, int uid, int pid, Object thread, long epoch, long expiresAt) {}
}
