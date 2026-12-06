package nep.timeline.cirno.hooks.android.activity;

import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Binder;
import android.os.Build;
import android.os.IBinder;
import android.os.UserHandle;
import android.util.SparseArray;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.Map;

import io.github.libxposed.api.XposedInterface.Chain;
import nep.timeline.cirno.framework.HookTarget;
import nep.timeline.cirno.hooks.android.intent.PendingIntentDispatchHook;
import nep.timeline.cirno.reflect.CakeReflection;
import nep.timeline.cirno.services.BackgroundStartGate;
import nep.timeline.cirno.services.BackgroundStartPolicy.CallerState;
import nep.timeline.cirno.services.BackgroundStartPolicy.Decision;

/** Limits only ordinary start/bind. The retrieve wrapper owns the scoped refusal. */
public final class ServiceStartGateHook extends ComponentGateHook {
    private static final String AM = "com.android.server.am.";
    private static final String AMS = AM + "ActivityManagerService";
    private static final String SERVICES = AM + "ActiveServices";
    private static final String RECORD = AM + "ServiceRecord";
    private static final String LOOKUP = SERVICES + "$ServiceLookupResult";
    private static final String THREAD = "android.app.IApplicationThread";
    private static final String CONNECTION = "android.app.IServiceConnection";
    private static final String PRIVILEGES = "android.app.BackgroundStartPrivileges";
    private static final String DELEGATE = "android.app.ForegroundServiceDelegationOptions";
    private static final String USER_CONTROLLER = AM + "UserController";

    private final int sdk = Build.VERSION.SDK_INT;
    private final ThreadLocal<Entry> entries = new ThreadLocal<>();
    private final ThreadLocal<Operation> operations = new ThreadLocal<>();
    private Method handleUser, associate, restarter;

    public ServiceStartGateHook(ClassLoader loader) { super(loader); }

    @Override protected HookTarget[] getTargets() {
        if (sdk < 31 || sdk > 36) return new HookTarget[0];
        requireField(SERVICES, "mAm", AMS);
        requireField(AMS, "mUserController", USER_CONTROLLER);
        requireField(SERVICES, "mServiceMap", SparseArray.class);
        requireField(SERVICES + "$ServiceMap", "mServicesByInstanceName", Map.class);
        requireField(SERVICES + "$ServiceMap", "mServicesByIntent", Map.class);
        requireField(LOOKUP, "record", RECORD);
        requireField(RECORD, "serviceInfo", ServiceInfo.class);
        requireField(RECORD, "packageName", String.class);
        requireField(RECORD, "userId", int.class);
        requireField(RECORD, "restarter", Runnable.class);
        if (sdk >= 33) requireField(RECORD, "isSdkSandbox", boolean.class);
        Method amsStart = method(AMS, "startService", ComponentName.class, entryStartArgs(sdk));
        Method amsBind = method(AMS, sdk <= 32 ? "bindIsolatedService" : "bindServiceInstance",
                int.class, bindArgs(sdk));
        Method start = method(SERVICES, "startServiceLocked", ComponentName.class, startArgs(sdk));
        Method bind = method(SERVICES, "bindServiceLocked", int.class, bindArgs(sdk));
        Method retrieve = method(SERVICES, "retrieveServiceLocked", LOOKUP, retrieveArgs(sdk));
        Method piStart = method(AMS + "$LocalService", "startServiceInPackage", ComponentName.class,
                sdk < 34 ? new Object[]{int.class, Intent.class, String.class, boolean.class, String.class,
                        String.class, int.class, boolean.class, IBinder.class}
                        : new Object[]{int.class, Intent.class, String.class, boolean.class, String.class,
                                String.class, int.class, PRIVILEGES});
        handleUser = method(USER_CONTROLLER, "handleIncomingUser", int.class, int.class, int.class,
                int.class, boolean.class, int.class, String.class, String.class);
        associate = method(AMS, "validateAssociationAllowedLocked", boolean.class,
                String.class, int.class, String.class, int.class);
        restarter = method(SERVICES + "$ServiceRestarter", "setService", void.class, RECORD);
        for (Method required : new Method[]{amsStart, amsBind, piStart, start, bind, retrieve, handleUser, associate, restarter}) {
            deopt(required);
        }
        return new HookTarget[]{outer(amsStart, chain -> entry(chain, false)), outer(amsBind, chain -> entry(chain, true)),
                outer(start, chain -> operation(chain, false)), outer(bind, chain -> operation(chain, true)),
                outer(retrieve, this::retrieve), outer(piStart, this::pendingIntentEntry)};
    }

    static Object[] entryStartArgs(int sdk) {
        Object[] base = {THREAD, Intent.class, String.class, boolean.class, String.class, String.class, int.class};
        return sdk < 34 ? base : append(base, boolean.class, int.class, String.class, String.class);
    }

    static Object[] startArgs(int sdk) {
        Object[] base = {THREAD, Intent.class, String.class, int.class, int.class, boolean.class,
                String.class, String.class, int.class};
        return sdk < 34 ? append(base, boolean.class, IBinder.class)
                : append(base, PRIVILEGES, boolean.class, int.class, String.class, String.class);
    }

    static Object[] bindArgs(int sdk) {
        Object[] base = {THREAD, IBinder.class, Intent.class, String.class, CONNECTION,
                sdk < 34 ? int.class : long.class, String.class};
        if (sdk <= 32) return append(base, String.class, int.class);
        if (sdk == 33) return append(base, boolean.class, int.class, String.class, String.class, int.class);
        return append(base, boolean.class, int.class, String.class, THREAD, String.class, int.class);
    }

    static Object[] retrieveArgs(int sdk) {
        Object[] base = sdk <= 32 ? new Object[]{Intent.class, String.class}
                : new Object[]{Intent.class, String.class, boolean.class, int.class, String.class};
        base = append(base, String.class, String.class, int.class, int.class, int.class,
                boolean.class, boolean.class, boolean.class, boolean.class);
        if (sdk == 34) return append(base, DELEGATE, boolean.class);
        if (sdk >= 35) return append(base, DELEGATE, boolean.class, boolean.class, boolean.class);
        return base;
    }

    private static Object[] append(Object[] base, Object... tail) {
        Object[] result = Arrays.copyOf(base, base.length + tail.length);
        System.arraycopy(tail, 0, result, base.length, tail.length);
        return result;
    }

    @Override protected void onHooked() {
        if (getInstalledHandleCount() != 6) { unhook(); return; }
        installInner(new Boundary(handleUser, this::handleUser, false),
                new Boundary(associate, this::associate, true), new Boundary(restarter, this::restarter, true));
    }

    private Object entry(Chain chain, boolean binding) throws Throwable {
        if (!enforcing()) return chain.proceed();
        Entry next = null;
        try {
            var args = chain.getArgs();
            next = new Entry((Intent) args.get(binding ? 2 : 1), args.get(0), Binder.getCallingUid(),
                    Binder.getCallingPid(), binding, null);
        } catch (Throwable ignored) { /* original entry handles malformed args */ }
        Entry previous = entries.get();
        set(entries, next);
        try { return chain.proceed(); }
        finally { set(entries, previous); }
    }

    private Object pendingIntentEntry(Chain chain) throws Throwable {
        if (!enforcing()) return chain.proceed();
        Entry next = null;
        try {
            var args = chain.getArgs();
            var pi = PendingIntentDispatchHook.current();
            if (pi != null && pi.isOrdinaryService((int) args.get(0), args.get(4)) && !(boolean) args.get(3)) {
                next = new Entry((Intent) args.get(1), pi.appThread(), pi.uid(), pi.pid(), false, pi);
            }
        } catch (Throwable ignored) { /* uncorrelated system operation */ }
        Entry previous = entries.get();
        set(entries, next);
        try { return chain.proceed(); }
        finally { set(entries, previous); }
    }

    private Object operation(Chain chain, boolean binding) throws Throwable {
        if (!enforcing()) return chain.proceed();
        Operation next = null;
        try {
            var args = chain.getArgs();
            Intent intent = (Intent) args.get(binding ? 2 : 1);
            boolean special = binding
                    ? args.get(6) != null || (sdk >= 33 && (boolean) args.get(7))
                    : (boolean) args.get(5) || (sdk >= 34 && ((boolean) args.get(10) || args.get(13) != null));
            if (intent != null && !special) {
                Object services = chain.getThisObject();
                Object ams = CakeReflection.getObjectField(services, "mAm");
                Entry entry = entries.get();
                CallerState caller = classify(entry, args.get(0), intent, binding, ams);
                if (!binding && entry != null && entry.intent == intent && entry.pi != null
                        && entry.pi == PendingIntentDispatchHook.current() && args.get(0) == null
                        && (int) args.get(3) == -1 && entry.pi.isOrdinaryService((int) args.get(4), args.get(6))) {
                    caller = classifyPid(ams, entry.uid, entry.pid, entry.thread);
                }
                if (caller != CallerState.UNKNOWN) next = new Operation(services, ams, intent, caller);
            }
        } catch (Throwable ignored) { /* no decision for unknown system operations */ }
        Operation previous = operations.get();
        set(operations, next);
        try { return chain.proceed(); }
        finally { set(operations, previous); }
    }

    private CallerState classify(Entry entry, Object thread, Intent intent, boolean binding, Object ams) {
        if (entry == null || entry.pi != null || entry.intent != intent || entry.binding != binding
                || entry.thread != thread || thread == null)
            return CallerState.UNKNOWN;
        Object process = CakeReflection.callMethod(ams, "getRecordForAppLOSP", thread);
        if (process == null) return CallerState.UNKNOWN;
        return ComponentCaller.fromWindowProcess(CakeReflection.callMethod(process, "getWindowProcessController"),
                entry.uid, entry.pid, thread, null);
    }

    private static CallerState classifyPid(Object ams, int uid, int pid, Object thread) {
        if (pid <= 0) return CallerState.UNKNOWN;
        Object pids = CakeReflection.getObjectField(ams, "mPidsSelfLocked");
        Object process;
        synchronized (pids) { process = CakeReflection.callMethod(pids, "get", pid); }
        if (process == null || CakeReflection.getIntField(process, "uid") != uid) return CallerState.UNKNOWN;
        return ComponentCaller.fromWindowProcess(CakeReflection.callMethod(process, "getWindowProcessController"),
                uid, pid, thread, null);
    }

    private Object retrieve(Chain chain) throws Throwable {
        Operation operation = operations.get();
        if (operation == null || operation.services != chain.getThisObject() || !enforcing()) return chain.proceed();
        Lookup next = null;
        try {
            var args = chain.getArgs();
            int offset = sdk >= 33 ? 3 : 0;
            if (args.get(0) == operation.intent && args.get(1) == null && (boolean) args.get(7 + offset)
                    && !(boolean) args.get(9 + offset) && (sdk <= 32 || !(boolean) args.get(2))
                    && (sdk < 34 || (args.get(14) == null && !(boolean) args.get(15)))
                    && (sdk < 35 || !(boolean) args.get(16))) {
                next = new Lookup((int) args.get(4 + offset), (int) args.get(5 + offset),
                        (int) args.get(6 + offset), (String) args.get(3 + offset));
            }
        } catch (Throwable ignored) { /* platform owns unresolved/special requests */ }
        Lookup previous = operation.lookup;
        operation.lookup = next;
        try {
            Object result = withRefusal(chain, next, () -> null);
            if (result == null || next == null || !enforcing()) return result;
            try {
                return denied(operation, CakeReflection.getObjectField(result, "record")) ? null : result;
            } catch (Throwable ignored) { return result; }
        } finally { operation.lookup = previous; }
    }

    private Object handleUser(Chain chain) throws Throwable {
        Object result = chain.proceed();
        Operation operation = operations.get();
        Lookup lookup = operation == null ? null : operation.lookup;
        if (lookup == null || lookup.user >= 0 || !enforcing()) return result;
        try {
            var args = chain.getArgs();
            if (chain.getThisObject() == CakeReflection.getObjectField(operation.ams, "mUserController")
                    && "service".equals(args.get(5)) && lookup.matches((int) args.get(0), (int) args.get(1),
                    (int) args.get(2), args.get(6))) lookup.user = (int) result;
        } catch (Throwable ignored) { /* unresolved user */ }
        return result;
    }

    private Object associate(Chain chain) throws Throwable {
        Object result = chain.proceed();
        Operation operation = operations.get();
        Lookup lookup = operation == null ? null : operation.lookup;
        if (!Boolean.TRUE.equals(result) || lookup == null || lookup.user < 0 || !enforcing()
                || chain.getThisObject() != operation.ams) return result;
        boolean block = false;
        try {
            var args = chain.getArgs();
            if (lookup.uid != (int) args.get(1) || !java.util.Objects.equals(lookup.pkg, args.get(0))) return result;
            Object record = existing(operation, lookup.user);
            if (record != null && args.get(2).equals(CakeReflection.getObjectField(record, "packageName"))) {
                ServiceInfo info = (ServiceInfo) CakeReflection.getObjectField(record, "serviceInfo");
                if (info != null && info.applicationInfo != null && info.applicationInfo.uid == (int) args.get(3)) {
                    block = denied(operation, record);
                }
            }
        } catch (Throwable ignored) { /* final record recheck still applies */ }
        if (block) throw new Refusal(lookup);
        return result;
    }

    private Object restarter(Chain chain) throws Throwable {
        Operation operation = operations.get();
        Lookup lookup = operation == null ? null : operation.lookup;
        if (lookup != null && lookup.user >= 0 && enforcing()) {
            boolean block = false;
            try {
                Object record = chain.getArgs().get(0);
                if (record != null && CakeReflection.getObjectField(record, "restarter") == chain.getThisObject())
                    block = denied(operation, record);
            } catch (Throwable ignored) { /* platform keeps normal registration */ }
            if (block) throw new Refusal(lookup);
        }
        return chain.proceed();
    }

    private static Object existing(Operation operation, int user) {
        var maps = (SparseArray<?>) CakeReflection.getObjectField(operation.services, "mServiceMap");
        Object map = maps.get(user);
        if (map == null) return null;
        ComponentName component = operation.intent.getComponent();
        Object record = component == null ? null
                : ((Map<?, ?>) CakeReflection.getObjectField(map, "mServicesByInstanceName")).get(component);
        return record != null ? record : ((Map<?, ?>) CakeReflection.getObjectField(map, "mServicesByIntent"))
                .get(new Intent.FilterComparison(operation.intent));
    }

    private boolean denied(Operation operation, Object record) {
        if (record == null || operation.lookup.user < 0) return false;
        ServiceInfo info = (ServiceInfo) CakeReflection.getObjectField(record, "serviceInfo");
        String pkg = (String) CakeReflection.getObjectField(record, "packageName");
        int user = CakeReflection.getIntField(record, "userId");
        if (info == null || info.applicationInfo == null || info.applicationInfo.uid < 0
                || (info.flags & (ServiceInfo.FLAG_EXTERNAL_SERVICE | ServiceInfo.FLAG_SINGLE_USER)) != 0
                || (sdk >= 33 && CakeReflection.getBooleanField(record, "isSdkSandbox"))
                || !info.applicationInfo.packageName.equals(pkg) || user != operation.lookup.user
                || UserHandle.getUserHandleForUid(info.applicationInfo.uid).hashCode() != user) return false;
        return BackgroundStartGate.evaluate(pkg, user, info.applicationInfo.uid, operation.caller, false)
                .decision() == Decision.BLOCK;
    }

    private static <T> void set(ThreadLocal<T> local, T value) {
        if (value == null) local.remove();
        else local.set(value);
    }

    private record Entry(Intent intent, Object thread, int uid, int pid, boolean binding,
            PendingIntentDispatchHook.Dispatch pi) {}

    private static final class Operation {
        final Object services, ams;
        final Intent intent;
        final CallerState caller;
        Lookup lookup;

        Operation(Object services, Object ams, Intent intent, CallerState caller) {
            this.services = services;
            this.ams = ams;
            this.intent = intent;
            this.caller = caller;
        }
    }

    private static final class Lookup {
        final int pid, uid, requestedUser;
        final String pkg;
        int user = -1;

        Lookup(int pid, int uid, int requestedUser, String pkg) {
            this.pid = pid;
            this.uid = uid;
            this.requestedUser = requestedUser;
            this.pkg = pkg;
        }

        boolean matches(int pid, int uid, int requestedUser, Object pkg) {
            return this.pid == pid && this.uid == uid && this.requestedUser == requestedUser
                    && java.util.Objects.equals(this.pkg, pkg);
        }
    }
}
