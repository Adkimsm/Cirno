package io.github.adkimsm.cirno.hooks.android.activity;

import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Binder;
import android.os.Build;
import android.os.Bundle;
import android.os.IBinder;
import android.os.UserHandle;
import android.util.SparseArray;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.Map;

import io.github.libxposed.api.XposedInterface.Chain;
import io.github.adkimsm.cirno.framework.HookTarget;
import io.github.adkimsm.cirno.binder.HookInteractionService;
import io.github.adkimsm.cirno.binder.InteractionProtocol;
import io.github.adkimsm.cirno.hooks.android.intent.PendingIntentDispatchHook;
import io.github.adkimsm.cirno.hooks.android.audio.SendMediaButtonHook;
import io.github.adkimsm.cirno.reflect.CakeReflection;
import io.github.adkimsm.cirno.services.BackgroundStartGate;
import io.github.adkimsm.cirno.services.BackgroundStartProtection;
import io.github.adkimsm.cirno.services.ComponentStartRecovery;
import io.github.adkimsm.cirno.services.ProcessIdentityAdapter;
import io.github.adkimsm.cirno.services.BackgroundStartPolicy.CallerState;
import io.github.adkimsm.cirno.services.BackgroundStartPolicy.Decision;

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
    private boolean reorderedAssociation, inlinedRestarter;
    private boolean threadedPiService, hasExtraRetrieveFlag;

    public ServiceStartGateHook(ClassLoader loader) { super(loader); }

    @Override protected HookTarget[] getTargets() {
        if (sdk < 31) return new HookTarget[0];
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
        Object[] bindEntry = bindArgs(sdk);
        Object[] deferredBind = bindEntry.clone();
        if (sdk >= 34) deferredBind[10] = AM + "ApplicationThreadDeferred";
        Method amsBind = methodWithFallback(AMS, sdk <= 32 ? "bindIsolatedService" : "bindServiceInstance",
                int.class, bindEntry, deferredBind);
        if (sdk >= 33) deopt(method(AMS, "bindServiceInstance", int.class,
                THREAD, IBinder.class, Intent.class, String.class, CONNECTION,
                sdk < 34 ? int.class : long.class, String.class, String.class, int.class));
        Method start = method(SERVICES, "startServiceLocked", ComponentName.class, startArgs(sdk));
        // Android 17 QPR2 appends callingUid and callingPid.
        Method bind = methodWithFallback(SERVICES, "bindServiceLocked", int.class, bindArgs(sdk),
                append(bindArgs(sdk), int.class, int.class));
        Method retrieve = methodWithFallback(SERVICES, "retrieveServiceLocked", LOOKUP, retrieveCandidates(sdk));
        hasExtraRetrieveFlag = hasExtraRetrieveFlag(retrieve.getParameterTypes());
        Object[] piArgs = sdk < 34 ? new Object[]{int.class, Intent.class, String.class, boolean.class, String.class,
                        String.class, int.class, boolean.class, IBinder.class}
                        : new Object[]{int.class, Intent.class, String.class, boolean.class, String.class,
                                String.class, int.class, PRIVILEGES};
        Object[] threadedPiArgs = new Object[piArgs.length + 1];
        threadedPiArgs[0] = THREAD;
        System.arraycopy(piArgs, 0, threadedPiArgs, 1, piArgs.length);
        Method piStart = methodWithFallback(AMS + "$LocalService", "startServiceInPackage", ComponentName.class, piArgs, threadedPiArgs);
        threadedPiService = piStart.getParameterTypes()[0].getName().equals(THREAD);
        handleUser = method(USER_CONTROLLER, "handleIncomingUser", int.class, int.class, int.class,
                int.class, boolean.class, int.class, String.class, String.class);
        associate = methodWithFallback(AMS, "validateAssociationAllowedLocked", boolean.class, associationArgs(sdk),
                new Object[]{int.class, int.class, int.class, Bundle.class, String.class, String.class});
        reorderedAssociation = associate.getParameterTypes()[0] == int.class;
        restarter = CakeReflection.findMethodExactIfExists(CakeReflection.findClass(SERVICES + "$ServiceRestarter", classLoader),
                "setService", RECORD);
        inlinedRestarter = restarter == null;
        if (inlinedRestarter) restarter = method(SERVICES, "generateAdditionalSeInfoFromService", String.class, Intent.class, RECORD);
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

    static Object[] associationArgs(int sdk) {
        Object[] base = {String.class, int.class, String.class, int.class};
        return sdk >= 37 ? append(base, int.class, Bundle.class) : base;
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

    static Object[][] retrieveCandidates(int sdk) {
        Object[] base = retrieveArgs(sdk);
        Object[] vendor = append(base, AM + "ProcessRecord", String.class);
        // On some Android 14 builds start forwards through a wrapper, but bind calls the final overload directly.
        return sdk == 34 ? new Object[][]{base, vendor, retrieveArgs(35)} : new Object[][]{base, vendor};
    }

    static boolean hasExtraRetrieveFlag(Object[] types) {
        return types.length > 16 && types[16] == boolean.class;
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
        Entry next = null;
        Object[] forwarded = null;
        HookInteractionService.TileAttempt attempt = null;
        HookInteractionService.TileBinding tileBinding = null;
        try {
            var args = chain.getArgs();
            Intent intent = (Intent) args.get(binding ? 2 : 1);
            IBinder marker = null;
            IBinder operation = null;
            if (binding && intent != null && (intent.hasExtra(InteractionProtocol.TILE_ATTEMPT_MARKER)
                    || intent.hasExtra(InteractionProtocol.TILE_OPERATION_MARKER))) {
                Bundle extras = intent.getExtras();
                Bundle originalExtras = new Bundle(extras);
                extras.remove(InteractionProtocol.TILE_ATTEMPT_MARKER);
                extras.remove(InteractionProtocol.TILE_OPERATION_MARKER);
                intent = new Intent(intent).replaceExtras(extras.isEmpty() ? null : extras);
                forwarded = args.toArray();
                forwarded[2] = intent;
                try { marker = originalExtras.getBinder(InteractionProtocol.TILE_ATTEMPT_MARKER); }
                catch (RuntimeException ignored) { /* malformed references are still removed */ }
                try { operation = originalExtras.getBinder(InteractionProtocol.TILE_OPERATION_MARKER); }
                catch (RuntimeException ignored) { /* malformed references are still removed */ }
            }
            if (isOperational()) {
                if (binding && marker != null) attempt = HookInteractionService.claimTileAttempt(marker, intent,
                        (int) args.get(args.size() - 1), Binder.getCallingUid(), Binder.getCallingPid(), args.get(0));
                if (binding && operation != null) tileBinding = HookInteractionService.claimTileBinding(operation, intent,
                        (int) args.get(args.size() - 1), Binder.getCallingUid(), Binder.getCallingPid(), args.get(0));
                var necessary = binding ? NecessaryServiceBindingHook.take(intent, args.get(4), (int) args.get(args.size() - 1)) : null;
                var media = !binding && (boolean) args.get(3) ? SendMediaButtonHook.takeReceiver(null, intent,
                        Binder.getCallingUid(), Binder.getCallingPid(), (int) args.get(6)) : null;
                next = new Entry(intent, args.get(0), Binder.getCallingUid(), Binder.getCallingPid(), binding,
                        null, necessary, binding ? args.get(4) : null, media, attempt, tileBinding);
            }
        } catch (Throwable ignored) { /* original entry handles malformed args */ }
        Entry previous = entries.get();
        set(entries, next);
        boolean accepted = false;
        try {
            Object result = forwarded == null ? chain.proceed() : chain.proceed(forwarded);
            accepted = binding && result instanceof Integer value && value > 0;
            return result;
        } finally {
            if (attempt != null) try { attempt.finish(accepted); } catch (Throwable ignored) { /* preserve platform result */ }
            if (tileBinding != null) try { tileBinding.finish(accepted); } catch (Throwable ignored) { /* preserve platform result */ }
            set(entries, previous);
        }
    }

    private Object pendingIntentEntry(Chain chain) throws Throwable {
        if (!isOperational()) return chain.proceed();
        Entry next = null;
        try {
            var args = chain.getArgs();
            var pi = PendingIntentDispatchHook.current();
            int offset = threadedPiService ? 1 : 0;
            if (pi != null && (!threadedPiService || args.get(0) == pi.appThread())
                    && pi.isService((int) args.get(offset), args.get(offset + 4), (boolean) args.get(offset + 3))) {
                next = new Entry((Intent) args.get(offset + 1), pi.appThread(), pi.uid(), pi.pid(), false, pi, null, null, null, null, null);
            }
        } catch (Throwable ignored) { /* uncorrelated system operation */ }
        Entry previous = entries.get();
        set(entries, next);
        try { return chain.proceed(); }
        finally { set(entries, previous); }
    }

    private Object operation(Chain chain, boolean binding) throws Throwable {
        if (!isOperational()) return chain.proceed();
        Operation next = null;
        try {
            var args = chain.getArgs();
            Intent intent = (Intent) args.get(binding ? 2 : 1);
            boolean foreground = !binding && (boolean) args.get(5);
            Entry entry = entries.get();
            boolean special = binding
                    ? args.get(6) != null || (sdk >= 33 && (boolean) args.get(7))
                    : (foreground && (entry == null || (entry.media == null && entry.pi == null)))
                            || (sdk >= 34 && ((boolean) args.get(10) || args.get(13) != null));
            if (intent != null && !special) {
                Object services = chain.getThisObject();
                Object ams = CakeReflection.getObjectField(services, "mAm");
                CallerState caller = classify(entry, args.get(0), intent, binding, ams);
                PendingIntentDispatchHook.Dispatch pi = null;
                if (!binding && entry != null && entry.intent == intent && entry.pi != null
                        && entry.pi == PendingIntentDispatchHook.current() && args.get(0) == (threadedPiService ? entry.pi.appThread() : null)
                        && (int) args.get(3) == -1 && entry.pi.isService((int) args.get(4), args.get(6), foreground)) {
                    pi = entry.pi;
                    caller = PendingIntentDispatchHook.automatic(pi) ? CallerState.BACKGROUND
                            : classifyPid(ams, entry.uid, entry.pid, entry.thread);
                }
                boolean sameBinding = binding && entry != null && entry.intent == intent && entry.thread == args.get(0)
                        && entry.connection == args.get(4);
                var tileAttempt = sameBinding ? entry.tileAttempt : null;
                var tileBinding = sameBinding ? entry.tileBinding : null;
                var necessary = sameBinding ? entry.necessary : null;
                // Only the final verified TileService is an automatic tile bind. A changed
                // target cannot inherit SystemUI visibility or the original classification.
                if (tileAttempt != null || tileBinding != null) caller = CallerState.UNKNOWN;
                var authorization = pi == null ? null : PendingIntentDispatchHook.authorization(pi.actual());
                var media = !binding && entry != null && entry.intent == intent && entry.thread == args.get(0) ? entry.media : null;
                if (caller != CallerState.UNKNOWN || authorization != null || necessary != null || pi != null || media != null
                        || tileAttempt != null || tileBinding != null)
                    next = new Operation(services, ams, intent, caller, authorization, necessary, pi, media, foreground, tileAttempt, tileBinding);
            }
        } catch (Throwable ignored) { /* no decision for unknown system operations */ }
        Operation previous = operations.get();
        set(operations, next);
        boolean delivered = false;
        boolean accepted = false;
        try {
            Object result = chain.proceed();
            accepted = binding ? result instanceof Integer value && value > 0
                    : next != null && next.finalInfo != null && result instanceof ComponentName component
                    && component.getPackageName().equals(next.finalInfo.packageName)
                    && component.getClassName().equals(next.finalInfo.name);
            if (!binding && accepted && next.authorization != null) {
                try {
                    next.authorization.deliveredService(next.finalInfo, next.intent);
                    delivered = true;
                } catch (Throwable ignored) { /* keep the original return */ }
            }
            return result;
        } finally {
            if (!accepted && next != null && next.recovery != null) {
                try { ComponentStartRecovery.cancel(next.recovery); }
                catch (Throwable ignored) { /* preserve platform failure */ }
            }
            if (!delivered && next != null && next.authorization != null) {
                try { next.authorization.rejectActivity(); }
                catch (Throwable ignored) { /* retain original failure */ }
            }
            set(operations, previous);
        }
    }

    private CallerState classify(Entry entry, Object thread, Intent intent, boolean binding, Object ams) {
        if (entry == null || entry.pi != null || entry.intent != intent || entry.binding != binding
                || entry.thread != thread || thread == null)
            return CallerState.UNKNOWN;
        Object process = CakeReflection.callMethod(ams, "getRecordForAppLOSP", thread);
        if (process == null) return CallerState.UNKNOWN;
        return ComponentCaller.fromWindowProcess(ProcessIdentityAdapter.windowProcess(process),
                entry.uid, entry.pid, thread, null);
    }

    private static CallerState classifyPid(Object ams, int uid, int pid, Object thread) {
        if (pid <= 0) return CallerState.UNKNOWN;
        Object pids = CakeReflection.getObjectField(ams, "mPidsSelfLocked");
        Object process;
        synchronized (pids) { process = CakeReflection.callMethod(pids, "get", pid); }
        if (process == null || CakeReflection.getIntField(process, "uid") != uid) return CallerState.UNKNOWN;
        return ComponentCaller.fromWindowProcess(ProcessIdentityAdapter.windowProcess(process),
                uid, pid, thread, null);
    }

    private Object retrieve(Chain chain) throws Throwable {
        Operation operation = operations.get();
        if (operation == null || operation.services != chain.getThisObject()) return chain.proceed();
        Lookup next = null;
        try {
            var args = chain.getArgs();
            int offset = sdk >= 33 ? 3 : 0;
            if (args.get(0) == operation.intent && args.get(1) == null && (boolean) args.get(7 + offset)
                    && !(boolean) args.get(9 + offset) && (sdk <= 32 || !(boolean) args.get(2))
                    && (sdk < 34 || (args.get(14) == null && !(boolean) args.get(15)))
                    && (!hasExtraRetrieveFlag || !(boolean) args.get(16))) {
                next = new Lookup((int) args.get(4 + offset), (int) args.get(5 + offset),
                        (int) args.get(6 + offset), (String) args.get(3 + offset));
            }
        } catch (Throwable ignored) { /* platform owns unresolved/special requests */ }
        Lookup previous = operation.lookup;
        operation.lookup = next;
        try {
            Object result = withRefusal(chain, next, () -> null);
            if (result == null || next == null) return result;
            try {
                Object record = CakeReflection.getObjectField(result, "record");
                if (denied(operation, record)) return null;
                if (((!operation.foreground && operation.caller == CallerState.FOREGROUND) || operation.necessary != null || operation.media)
                        && operation.finalInfo != null && operation.recovery == null)
                    operation.recovery = ComponentStartRecovery.request(operation.finalInfo,
                            operation.media ? BackgroundStartProtection.Kind.MEDIA : BackgroundStartProtection.Kind.SERVICE);
                return result;
            } catch (Throwable ignored) { return result; }
        } finally { operation.lookup = previous; }
    }

    private Object handleUser(Chain chain) throws Throwable {
        Object result = chain.proceed();
        Operation operation = operations.get();
        Lookup lookup = operation == null ? null : operation.lookup;
        if (lookup == null || lookup.user >= 0) return result;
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
        if (!Boolean.TRUE.equals(result) || lookup == null || lookup.user < 0
                || chain.getThisObject() != operation.ams) return result;
        boolean block = false;
        try {
            var args = chain.getArgs();
            if (lookup.uid != (int) args.get(reorderedAssociation ? 0 : 1)
                    || !java.util.Objects.equals(lookup.pkg, args.get(reorderedAssociation ? 4 : 0))) return result;
            Object record = existing(operation, lookup.user);
            if (record != null && java.util.Objects.equals(args.get(reorderedAssociation ? 5 : 2), CakeReflection.getObjectField(record, "packageName"))) {
                ServiceInfo info = (ServiceInfo) CakeReflection.getObjectField(record, "serviceInfo");
                if (info != null && info.applicationInfo != null && info.applicationInfo.uid == (int) args.get(reorderedAssociation ? 1 : 3)) {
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
        if (lookup != null && lookup.user >= 0) {
            boolean block = false;
            try {
                Object record = chain.getArgs().get(inlinedRestarter ? 1 : 0);
                if (record != null && (inlinedRestarter ? chain.getThisObject() == operation.services
                        && chain.getArgs().get(0) == operation.intent
                        : CakeReflection.getObjectField(record, "restarter") == chain.getThisObject()))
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
        operation.finalInfo = null;
        operation.media = false;
        if (operation.tileBinding != null) operation.tileBinding.resetMatch();
        if (record == null || operation.lookup.user < 0) return false;
        ServiceInfo info = (ServiceInfo) CakeReflection.getObjectField(record, "serviceInfo");
        String pkg = (String) CakeReflection.getObjectField(record, "packageName");
        int user = CakeReflection.getIntField(record, "userId");
        if (info == null || info.applicationInfo == null || info.applicationInfo.uid < 0
                || (info.flags & (ServiceInfo.FLAG_EXTERNAL_SERVICE | ServiceInfo.FLAG_SINGLE_USER)) != 0
                || (sdk >= 33 && CakeReflection.getBooleanField(record, "isSdkSandbox"))
                || !info.applicationInfo.packageName.equals(pkg) || user != operation.lookup.user
                || UserHandle.getUserHandleForUid(info.applicationInfo.uid).hashCode() != user) return false;
        boolean authorized = false;
        if (operation.authorization != null) {
            authorized = operation.taken ? operation.authorization.matchesService(info, operation.intent)
                    : operation.authorization.takeService(info, operation.intent);
            operation.taken = true;
            operation.finalInfo = authorized ? info : null;
        }
        if (operation.necessary != null && operation.necessary.matches(info, user)) authorized = true;
        operation.media = PendingIntentDispatchHook.matchesMediaComponent(operation.pi, info, operation.intent, user, false);
        if (operation.directMedia != null) operation.media = operation.directMedia.matchesComponent(
                operation.intent.getComponent(), info, operation.intent, user);
        if (operation.caller == CallerState.FOREGROUND || (operation.necessary != null && authorized) || operation.media) {
            operation.finalInfo = info;
        }
        boolean tile = operation.tileAttempt != null && operation.tileAttempt.matches(info);
        if (operation.tileBinding != null && operation.tileBinding.matches(info)) authorized = true;
        if (tile) operation.finalInfo = info;
        boolean blocked = !operation.foreground && enforcing()
                && BackgroundStartGate.evaluate(pkg, user, info.applicationInfo.uid,
                        tile ? CallerState.BACKGROUND : operation.caller, authorized || operation.media).decision() == Decision.BLOCK;
        if (blocked && tile) operation.tileAttempt.blocked(info);
        return blocked;
    }

    private static <T> void set(ThreadLocal<T> local, T value) {
        if (value == null) local.remove();
        else local.set(value);
    }

    private record Entry(Intent intent, Object thread, int uid, int pid, boolean binding,
            PendingIntentDispatchHook.Dispatch pi, NecessaryServiceBindingHook.Transport necessary, Object connection,
            SendMediaButtonHook.MediaReceiver media, HookInteractionService.TileAttempt tileAttempt,
            HookInteractionService.TileBinding tileBinding) {}

    private static final class Operation {
        final Object services, ams;
        final Intent intent;
        final CallerState caller;
        final HookInteractionService.DispatchAuthorization authorization;
        final NecessaryServiceBindingHook.Transport necessary;
        final PendingIntentDispatchHook.Dispatch pi;
        final SendMediaButtonHook.MediaReceiver directMedia;
        final boolean foreground;
        final HookInteractionService.TileAttempt tileAttempt;
        final HookInteractionService.TileBinding tileBinding;
        ServiceInfo finalInfo;
        BackgroundStartProtection.Lease recovery;
        boolean taken, media;
        Lookup lookup;

        Operation(Object services, Object ams, Intent intent, CallerState caller,
                HookInteractionService.DispatchAuthorization authorization, NecessaryServiceBindingHook.Transport necessary,
                PendingIntentDispatchHook.Dispatch pi, SendMediaButtonHook.MediaReceiver directMedia, boolean foreground,
                HookInteractionService.TileAttempt tileAttempt, HookInteractionService.TileBinding tileBinding) {
            this.services = services;
            this.ams = ams;
            this.intent = intent;
            this.caller = caller;
            this.authorization = authorization;
            this.necessary = necessary;
            this.pi = pi;
            this.directMedia = directMedia;
            this.foreground = foreground;
            this.tileAttempt = tileAttempt;
            this.tileBinding = tileBinding;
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
