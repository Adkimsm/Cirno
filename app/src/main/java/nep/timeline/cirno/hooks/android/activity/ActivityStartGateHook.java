package nep.timeline.cirno.hooks.android.activity;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.ActivityOptions;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.os.Build;
import android.os.IBinder;
import android.os.UserHandle;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;

import io.github.libxposed.api.XposedInterface.Chain;
import nep.timeline.cirno.framework.HookTarget;
import nep.timeline.cirno.binder.HookInteractionService;
import nep.timeline.cirno.hooks.android.intent.PendingIntentDispatchHook;
import nep.timeline.cirno.log.Log;
import nep.timeline.cirno.reflect.CakeReflection;
import nep.timeline.cirno.services.BackgroundStartGate;
import nep.timeline.cirno.services.BackgroundStartPolicy.CallerState;
import nep.timeline.cirno.services.BackgroundStartPolicy.Decision;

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
    private final ThreadLocal<Request> requests = new ThreadLocal<>();
    private final int sdk = Build.VERSION.SDK_INT;
    private Method permission, initial, redirect, sendResult, abortOptions, findSource;
    private int aborted, started, taskToFront, deliveredToTop;

    public ActivityStartGateHook(ClassLoader loader) { super(loader); }

    @Override protected HookTarget[] getTargets() {
        if (sdk < 31 || sdk > 36) return new HookTarget[0];
        String request = STARTER + "$Request";
        requireField(request, "caller", "android.app.IApplicationThread");
        requireField(request, "realCallingUid", int.class);
        requireField(request, "realCallingPid", int.class);
        requireField(request, "originatingPendingIntent", "com.android.server.am.PendingIntentRecord");
        requireField(request, "activityInfo", ActivityInfo.class);
        requireField(request, "intent", Intent.class);
        requireField(request, "resultTo", IBinder.class);
        requireField(STARTER, "mSupervisor", SUPERVISOR);
        requireField(STARTER, "mService", WM + "ActivityTaskManagerService");
        requireField(STARTER, "mInterceptor", INTERCEPTOR);
        requireField(STARTER, "mOptions", ActivityOptions.class);
        requireField(INTERCEPTOR, "mAInfo", ActivityInfo.class);
        requireField(RECORD, "info", ActivityInfo.class);
        requireField(RECORD, "intent", Intent.class);
        requireField(RECORD, "resultTo", RECORD);
        requireField(RECORD, "resultWho", String.class);
        requireField(RECORD, "requestCode", int.class);
        requireField(RECORD, "app", PROCESS);
        Method execute = method(STARTER, "executeRequest", int.class, request);
        Method inner = method(STARTER, "startActivityInner", int.class, innerArgs(sdk));
        Method unchecked = method(STARTER, "startActivityUnchecked", int.class,
                sdk == 36 ? append(innerArgs(sdk), WM + "Transition", boolean.class) : innerArgs(sdk));
        initial = method(STARTER, "setInitialState", void.class, initialArgs(sdk));
        permission = method(SUPERVISOR, "checkStartAnyActivityPermission", boolean.class, Intent.class,
                ActivityInfo.class, String.class, int.class, int.class, int.class, String.class, String.class,
                boolean.class, boolean.class, PROCESS, RECORD, TASK);
        var signature = new ArrayList<>(Arrays.asList(Intent.class, android.content.pm.ResolveInfo.class,
                ActivityInfo.class, String.class, TASK));
        if (sdk >= 34) signature.add(FRAGMENT);
        signature.addAll(Arrays.asList(int.class, int.class, ActivityOptions.class));
        if (sdk >= 35) signature.add(AREA);
        if (sdk == 36) signature.add(boolean.class);
        redirect = method(INTERCEPTOR, "intercept", boolean.class, signature.toArray());
        sendResult = method(RECORD, "sendResult", void.class, sdk >= 35
                ? new Object[]{int.class, String.class, int.class, int.class, Intent.class, IBinder.class, GRANTS}
                : new Object[]{int.class, String.class, int.class, int.class, Intent.class, GRANTS});
        abortOptions = method(ActivityOptions.class.getName(), "abort", void.class, ActivityOptions.class);
        findSource = method(sdk == 31 ? WM + "RootWindowContainer" : RECORD, "isInAnyTask", RECORD, IBinder.class);
        aborted = (int) CakeReflection.getStaticObjectField(ActivityManager.class, "START_ABORTED");
        started = (int) CakeReflection.getStaticObjectField(ActivityManager.class, "START_SUCCESS");
        taskToFront = (int) CakeReflection.getStaticObjectField(ActivityManager.class, "START_TASK_TO_FRONT");
        deliveredToTop = (int) CakeReflection.getStaticObjectField(ActivityManager.class, "START_DELIVERED_TO_TOP");
        for (Method required : new Method[]{execute, inner, unchecked, initial, permission, redirect}) deopt(required);
        return new HookTarget[]{outer(execute, this::execute), outer(inner, this::inner)};
    }

    static Object[] innerArgs(int sdk) {
        if (sdk == 31) return new Object[]{RECORD, RECORD, SESSION, INTERACTOR, int.class, boolean.class,
                ActivityOptions.class, TASK, boolean.class, GRANTS};
        if (sdk <= 33) return new Object[]{RECORD, RECORD, SESSION, INTERACTOR, int.class, boolean.class,
                ActivityOptions.class, TASK, FRAGMENT, boolean.class, GRANTS};
        return new Object[]{RECORD, RECORD, SESSION, INTERACTOR, int.class, ActivityOptions.class,
                TASK, FRAGMENT, sdk == 34 ? int.class : VERDICT, GRANTS, int.class};
    }

    static Object[] initialArgs(int sdk) {
        if (sdk == 31) return new Object[]{RECORD, ActivityOptions.class, TASK, boolean.class, int.class,
                RECORD, SESSION, INTERACTOR, boolean.class};
        if (sdk <= 33) return new Object[]{RECORD, ActivityOptions.class, TASK, FRAGMENT, boolean.class,
                int.class, RECORD, SESSION, INTERACTOR, boolean.class};
        return new Object[]{RECORD, ActivityOptions.class, TASK, FRAGMENT, int.class, RECORD, SESSION,
                INTERACTOR, int.class, int.class};
    }

    private static Object[] append(Object[] first, Object... rest) {
        Object[] result = Arrays.copyOf(first, first.length + rest.length);
        System.arraycopy(rest, 0, result, first.length, rest.length);
        return result;
    }

    @Override protected void onHooked() {
        if (getInstalledHandleCount() != 2) { unhook(); return; }
        installInner(new Boundary(permission, this::permission, false), new Boundary(redirect, this::redirect, false),
                new Boundary(initial, this::initial, true));
    }

    private Object execute(Chain chain) throws Throwable {
        if (!isOperational()) return chain.proceed();
        if (!enforcing() && PendingIntentDispatchHook.current() == null) return chain.proceed();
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
                    (IBinder) CakeReflection.getObjectField(request, "resultTo"));
        } catch (Throwable ignored) { /* delegate when request shape is unknown */ }
        Request previous = requests.get();
        if (next == null) requests.remove();
        else requests.set(next);
        try {
            Object result = chain.proceed();
            if (next != null && next.finalAuthorized && next.authorization != null && result instanceof Integer code
                    && (code == started || code == taskToFront || code == deliveredToTop)) {
                next.authorization.deliveredActivity();
            }
            return result;
        } finally {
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
            var authorization = PendingIntentDispatchHook.authorization(request.pi);
            if (authorization != null && authorization.takeActivity(request.info, request.intent)) {
                request.authorization = authorization;
            }
            if (!enforcing()) return result;
            int pid = (int) args.get(4);
            int uid = (int) args.get(5);
            request.caller = caller(request, args.get(10), uid, pid);
            if (request.info != null && decide(request.info, request.caller, request.authorization)) return false;
        } catch (Throwable ignored) { /* keep the platform permission result */ }
        return result;
    }

    private CallerState caller(Request request, Object process, int uid, int pid) throws ReflectiveOperationException {
        if (request.pi != null) {
            var send = PendingIntentDispatchHook.current();
            if (send == null || !send.matches(request.pi) || send.uid() != request.uid
                    || (request.pid > 0 && send.pid() != request.pid)) return CallerState.UNKNOWN;
            Object service = CakeReflection.getObjectField(request.starter, "mService");
            Object sender = CakeReflection.callMethod(service, "getProcessController", send.pid(), send.uid());
            return ComponentCaller.fromWindowProcess(sender, send.uid(), send.pid(), send.appThread(), null);
        }
        if (request.thread == null || request.uid != uid || request.pid != pid) return CallerState.UNKNOWN;
        Object root = sdk == 31 ? CakeReflection.getObjectField(request.starter, "mRootWindowContainer") : null;
        Object source = request.source == null ? null : findSource.invoke(root, request.source);
        return ComponentCaller.fromWindowProcess(process, uid, pid, request.thread, source);
    }

    private Object redirect(Chain chain) throws Throwable {
        Object result = chain.proceed();
        Request request = requests.get();
        if (Boolean.TRUE.equals(result) && request != null && request.checked && enforcing()) {
            try {
                if (chain.getThisObject() == CakeReflection.getObjectField(request.starter, "mInterceptor")
                        && chain.getArgs().get(0) == request.intent && chain.getArgs().get(2) == request.info) {
                    request.redirected = CakeReflection.getObjectField(chain.getThisObject(), "mAInfo");
                }
            } catch (Throwable ignored) { /* no redirect evidence */ }
        }
        return result;
    }

    private Object inner(Chain chain) throws Throwable {
        Request request = requests.get();
        if (request == null || request.starter != chain.getThisObject()
                || (!enforcing() && request.authorization == null)) return chain.proceed();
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
                || (!enforcing() && request.authorization == null)) return result;
        boolean denied = false;
        try {
            Object record = chain.getArgs().get(0);
            if (request.inner == null || request.inner != record) return result;
            ActivityInfo info = (ActivityInfo) CakeReflection.getObjectField(record, "info");
            if (request.authorization != null) {
                request.finalAuthorized = request.authorization.matchesActivity(info,
                        (Intent) CakeReflection.getObjectField(record, "intent"));
                if (!request.finalAuthorized) request.authorization = null;
            }
            // A replacement ActivityInfo is evaluated anew; redirect observation is not proof
            // that this is a supported necessary system operation.
            if (request.redirected != null && info != request.redirected) request.redirected = null;
            if (enforcing()) denied = decide(info, request.caller, request.authorization);
        } catch (Throwable ignored) { /* unknown final target */ }
        if (denied) throw new Refusal(request);
        return result;
    }

    private static boolean decide(ActivityInfo info, CallerState caller,
            HookInteractionService.DispatchAuthorization authorization) {
        if (info == null || info.applicationInfo == null || info.applicationInfo.uid < 0
                || caller == CallerState.UNKNOWN) return false;
        int user = UserHandle.getUserHandleForUid(info.applicationInfo.uid).hashCode();
        return BackgroundStartGate.evaluate(info.packageName, user, info.applicationInfo.uid, caller,
                authorization != null)
                .decision() == Decision.BLOCK;
    }

    private void cleanup(Object record, Object starter) {
        try {
            Object receiver = CakeReflection.getObjectField(record, "resultTo");
            if (receiver != null) {
                String who = (String) CakeReflection.getObjectField(record, "resultWho");
                int code = CakeReflection.getIntField(record, "requestCode");
                CakeReflection.setObjectField(record, "resultTo", null);
                Object[] args = sdk >= 35 ? new Object[]{-1, who, code, Activity.RESULT_CANCELED, null, null, null}
                        : new Object[]{-1, who, code, Activity.RESULT_CANCELED, null, null};
                sendResult.invoke(receiver, args);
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
        final int uid, pid;
        final IBinder source;
        CallerState caller = CallerState.UNKNOWN;
        HookInteractionService.DispatchAuthorization authorization;
        Object inner, redirected;
        boolean checked, finalAuthorized;

        Request(Object starter, Object supervisor, Intent intent, ActivityInfo info, int uid, int pid,
                Object thread, Object pi, IBinder source) {
            this.starter = starter;
            this.supervisor = supervisor;
            this.intent = intent;
            this.info = info;
            this.uid = uid;
            this.pid = pid;
            this.thread = thread;
            this.pi = pi;
            this.source = source;
        }
    }
}
