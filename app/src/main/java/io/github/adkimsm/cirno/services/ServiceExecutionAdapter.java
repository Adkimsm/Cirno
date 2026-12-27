package io.github.adkimsm.cirno.services;

import android.os.Handler;
import android.util.ArraySet;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

/** Fixed AOSP service lifecycle contracts, not an overload guessing adapter. */
public final class ServiceExecutionAdapter {
    public static final String AM = "com.android.server.am.";
    public record Spec(String owner, String name, String result, List<String> arguments) {}
    private final Field handler, constants, psrApp, app, nesting, start,
            pid, uid, killed, thread, processServices, foreground, executing, pending, timeout,
            backgroundTimeout;

    public static boolean supported(int sdk) { return sdk >= 31; }

    public static List<Spec> specifications(int sdk) {
        return specifications(sdk, sdk >= 35);
    }

    public static List<Spec> specifications(int sdk, boolean deferredTimeout) {
        if (!supported(sdk)) return List.of();
        String s = AM + "ServiceRecord", p = AM + "ProcessRecord";
        List<Spec> specs = new ArrayList<>();
        specs.add(spec("ActiveServices", "bumpServiceExecutingLocked", sdk >= 35 ? "void" : "boolean",
                sdk >= 37 ? new String[]{s, "boolean", "java.lang.String", "int", "boolean", "int"}
                        : sdk >= 35 ? new String[]{s, "boolean", "java.lang.String", "int", "boolean"}
                        : new String[]{s, "boolean", "java.lang.String", sdk >= 34 ? "int" : "java.lang.String"}));
        specs.add(spec("ActiveServices", "serviceDoneExecutingLocked", "void",
                sdk >= 37 ? new String[]{s, "int", "int", "int", "boolean"}
                        : sdk >= 35 ? new String[]{s, "int", "int", "int", "boolean", "android.content.Intent"}
                        : new String[]{s, "int", "int", "int", "boolean"}));
        specs.add(spec("ActiveServices", "serviceDoneExecutingLocked", "void",
                sdk >= 34 ? new String[]{s, "boolean", "boolean", "boolean", "int"}
                        : new String[]{s, "boolean", "boolean", "boolean"}));
        specs.add(spec("ActiveServices", "publishServiceLocked", "void", s,
                sdk >= 37 ? AM + "IntentBindRecord" : "android.content.Intent", "android.os.IBinder"));
        specs.add(spec("ActiveServices", "unbindFinishedLocked", "void",
                sdk >= 37 ? new String[]{s, AM + "IntentBindRecord"}
                        : sdk >= 36 ? new String[]{s, "android.content.Intent"} : new String[]{s, "android.content.Intent", "boolean"}));
        specs.add(spec("ActiveServices", "serviceProcessGoneLocked", "void", s, "boolean"));
        specs.add(spec("ActiveServices", "killServicesLocked", "void", p, "boolean"));
        specs.add(spec("ActivityManagerService", "publishService", "void", "android.os.IBinder",
                sdk >= 37 ? "android.os.IBinder" : "android.content.Intent", "android.os.IBinder"));
        specs.add(spec("ActivityManagerService", "unbindFinished", "void",
                sdk >= 37 ? new String[]{"android.os.IBinder", "android.os.IBinder"}
                        : sdk >= 36 ? new String[]{"android.os.IBinder", "android.content.Intent"}
                        : new String[]{"android.os.IBinder", "android.content.Intent", "boolean"}));
        specs.add(spec("ActivityManagerService", "serviceDoneExecuting", "void",
                sdk >= 37 ? new String[]{"android.os.IBinder", "int", "int", "int"}
                        : sdk >= 35 ? new String[]{"android.os.IBinder", "int", "int", "int", "android.content.Intent"}
                        : new String[]{"android.os.IBinder", "int", "int", "int"}));
        if (deferredTimeout) specs.add(spec("ProcessServiceRecord", "scheduleServiceTimeoutIfNeededLocked", "void"));
        return List.copyOf(specs);
    }

    /** Direct callers of private observation points, to cover compiled call sites. */
    public static List<Spec> dispatchCallers(int sdk) {
        return dispatchCallers(sdk, sdk >= 35);
    }

    static List<Spec> dispatchCallers(int sdk, boolean deferredTimeout) {
        if (!supported(sdk)) return List.of();
        String s = AM + "ServiceRecord", p = AM + "ProcessRecord";
        List<Spec> result = new ArrayList<>();
        result.add(spec("ActiveServices", "requestServiceBindingLocked", "boolean", sdk >= 35
                ? new String[]{s, AM + "IntentBindRecord", "boolean", "boolean", "int"}
                : new String[]{s, AM + "IntentBindRecord", "boolean", "boolean"}));
        result.add(spec("ActiveServices", "realStartServiceLocked", "void", sdk >= 35
                ? new String[]{s, p, "android.app.IApplicationThread", "int", AM + "UidRecord", "boolean", "boolean", "int"}
                : new String[]{s, p, "android.app.IApplicationThread", "int", AM + "UidRecord", "boolean", "boolean"}));
        result.add(spec("ActiveServices", "sendServiceArgsLocked", "void", s, "boolean", "boolean"));
        result.add(spec("ActiveServices", "bringDownServiceLocked", "void", sdk >= 37
                ? new String[]{s, "boolean", "int"} : new String[]{s, "boolean"}));
        result.add(spec("ActiveServices", "removeConnectionLocked", sdk >= 35 ? "int" : "void",
                AM + "ConnectionRecord", p, "com.android.server.wm.ActivityServiceConnectionsHolder", "boolean"));
        if (deferredTimeout) {
            result.add(spec("ProcessServiceRecord", "onProcessUnfrozen", "void"));
            result.add(spec("ProcessServiceRecord", "onProcessFrozenCancelled", "void"));
        }
        return List.copyOf(result);
    }

    private static Spec spec(String owner, String name, String result, String... arguments) {
        return new Spec(AM + owner, name, result, List.of(arguments));
    }

    public static boolean matches(Method method, Spec spec) {
        if (!method.getDeclaringClass().getName().equals(spec.owner())
                || !method.getName().equals(spec.name()) || method.isBridge()
                || !method.getReturnType().getName().equals(spec.result())) return false;
        Class<?>[] parameters = method.getParameterTypes();
        if (parameters.length != spec.arguments().size()) return false;
        for (int i = 0; i < parameters.length; i++)
            if (!parameters[i].getName().equals(spec.arguments().get(i))) return false;
        return true;
    }

    public static Method resolve(ClassLoader loader, Spec spec, int sdk) throws ReflectiveOperationException {
        Class<?> type = Class.forName(spec.owner(), false, loader);
        for (Method method : type.getDeclaredMethods())
            if (matches(method, spec)) return method;
        for (Spec fallback : alternatives(spec, sdk)) {
            for (Method method : type.getDeclaredMethods())
                if (matches(method, fallback)) return method;
        }
        throw new NoSuchMethodException(spec.toString());
    }

    public List<Spec> dispatchCallers(ClassLoader loader, int sdk) throws ReflectiveOperationException {
        List<Spec> result = new ArrayList<>();
        for (Spec spec : dispatchCallers(sdk, hasDeferredTimeout())) {
            try { resolve(loader, spec, sdk); result.add(spec); }
            catch (NoSuchMethodException absent) {
                Spec fallback = switch (spec.name()) {
                    case "onProcessUnfrozen" -> spec("CachedAppOptimizer$FreezeHandler", "reportUnfreeze", "void",
                            AM + "ProcessRecord", "int", "int", "java.lang.String", "int");
                    case "onProcessFrozenCancelled" -> spec("CachedAppOptimizer", "onProcessFrozenCancelled", "void", AM + "ProcessRecord");
                    default -> throw absent;
                };
                resolve(loader, fallback, sdk);
                result.add(fallback);
            }
        }
        return List.copyOf(result);
    }

    static List<Spec> alternatives(Spec spec, int sdk) {
        String s = AM + "ServiceRecord", p = AM + "ProcessRecord";
        String[] args = switch (spec.name()) {
            case "unbindFinishedLocked" -> sdk == 35 ? new String[]{s, "android.content.Intent"} : null;
            case "unbindFinished" -> sdk == 35 ? new String[]{"android.os.IBinder", "android.content.Intent"} : null;
            case "bumpServiceExecutingLocked" -> new String[]{s, "boolean", "java.lang.String", "int", "boolean"};
            case "serviceDoneExecutingLocked" -> spec.arguments().get(1).equals("int")
                    ? new String[]{s, "int", "int", "int"} : null;
            case "killServicesLocked" -> new String[]{p, "boolean", "boolean"};
            case "realStartServiceLocked" -> new String[]{s, p, "android.app.IApplicationThread", "boolean", "int"};
            case "bringDownServiceLocked" -> new String[]{s, "boolean"};
            default -> null;
        };
        List<Spec> result = new ArrayList<>();
        if (args != null) result.add(new Spec(spec.owner(), spec.name(), spec.result(), List.of(args)));
        // Android 14 ROMs can backport individual service methods, including changes to return types.
        if (sdk == 34) switch (spec.name()) {
            case "requestServiceBindingLocked", "realStartServiceLocked" -> result.add(append(spec, "int"));
            case "removeConnectionLocked" -> result.add(new Spec(spec.owner(), spec.name(), "int", spec.arguments()));
            case "bumpServiceExecutingLocked" -> result.add(new Spec(spec.owner(), spec.name(), "void", List.of(args)));
            case "serviceDoneExecuting", "serviceDoneExecutingLocked" -> {
                if (spec.arguments().get(1).equals("int")) result.add(append(spec, "android.content.Intent"));
            }
        }
        // Android 17 QPR2 passes the caller UID and PID into these private methods.
        if (sdk >= 37) switch (spec.name()) {
            case "bringDownServiceLocked", "removeConnectionLocked", "publishServiceLocked" ->
                    result.add(append(append(spec, "int"), "int"));
        }
        // Some Android 16 builds use binding tokens and omit the completion Intent.
        if (sdk == 36) {
            String binder = "android.os.IBinder", binding = AM + "IntentBindRecord";
            String[] updated = switch (spec.name()) {
                case "publishServiceLocked" -> new String[]{s, binding, binder};
                case "unbindFinishedLocked" -> new String[]{s, binding};
                case "publishService" -> new String[]{binder, binder, binder};
                case "unbindFinished" -> new String[]{binder, binder};
                case "serviceDoneExecuting" -> new String[]{binder, "int", "int", "int"};
                case "serviceDoneExecutingLocked" -> spec.arguments().get(1).equals("int")
                        ? new String[]{s, "int", "int", "int", "boolean"} : null;
                default -> null;
            };
            if (updated != null) result.add(new Spec(spec.owner(), spec.name(), spec.result(), List.of(updated)));
        }
        return List.copyOf(result);
    }

    private static Spec append(Spec spec, String type) {
        List<String> args = new ArrayList<>(spec.arguments());
        args.add(type);
        return new Spec(spec.owner(), spec.name(), spec.result(), List.copyOf(args));
    }

    public ServiceExecutionAdapter(ClassLoader loader, int sdk) throws ReflectiveOperationException {
        if (!supported(sdk)) throw new IllegalArgumentException("Unverified SDK " + sdk);
        Class<?> ams = Class.forName(AM + "ActivityManagerService", false, loader);
        Class<?> active = Class.forName(AM + "ActiveServices", false, loader);
        Class<?> process = Class.forName(AM + "ProcessRecord", false, loader);
        Class<?> service = Class.forName(AM + "ServiceRecord", false, loader);
        Class<?> psr = Class.forName(AM + "ProcessServiceRecord", false, loader);
        handler = field(ams, "mHandler", null);
        if (!Handler.class.isAssignableFrom(handler.getType())) throw new NoSuchFieldException("mHandler type");
        pending = pendingField(psr, sdk);
        psrApp = pending != null ? field(psr, "mApp", process) : null;
        constants = sdk >= 34 ? field(ams, "mConstants", Class.forName(AM + "ActivityManagerConstants", false, loader)) : null;
        app = hostField(service, process, sdk);
        nesting = field(service, "executeNesting", int.class);
        start = field(service, "executingStart", long.class);
        pid = field(process, "mPid", int.class);
        uid = field(process, "uid", int.class);
        killed = field(process, "mKilled", boolean.class);
        thread = field(process, "mThread", null);
        if (!Class.forName("android.app.IApplicationThread", false, loader).isAssignableFrom(thread.getType()))
            throw new NoSuchFieldException("mThread type");
        processServices = field(process, "mServices", psr);
        foreground = field(psr, "mExecServicesFg", boolean.class);
        executing = field(psr, "mExecutingServices", ArraySet.class);
        Class<?> timeoutOwner = sdk >= 34 ? constants.getType() : active;
        timeout = field(timeoutOwner, "SERVICE_TIMEOUT", sdk >= 34 ? long.class : int.class);
        backgroundTimeout = field(timeoutOwner, "SERVICE_BACKGROUND_TIMEOUT", sdk >= 34 ? long.class : int.class);
    }

    public boolean hasDeferredTimeout() { return pending != null; }

    static Field pendingField(Class<?> psr, int sdk) throws ReflectiveOperationException {
        if (sdk < 34) return null;
        Field field;
        try { field = LocationRegistrationAdapter.findField(psr, "mScheduleServiceTimeoutPending"); }
        catch (NoSuchFieldException missing) {
            if (sdk == 34) return null;
            throw missing;
        }
        if (field.getType() != boolean.class) throw new NoSuchFieldException("mScheduleServiceTimeoutPending type");
        return field;
    }

    static Field hostField(Class<?> service, Class<?> process, int sdk) throws ReflectiveOperationException {
        try { return field(service, sdk >= 37 ? "mHostProcess" : "app", process); }
        catch (NoSuchFieldException ignored) { return field(service, sdk >= 37 ? "app" : "mHostProcess", process); }
    }

    static Field field(Class<?> type, String name, Class<?> expected) throws ReflectiveOperationException {
        Field result = LocationRegistrationAdapter.findField(type, name);
        // Android 17 may declare the host as ProcessRecordInternal in a base class.
        if (expected != null && result.getType() != expected
                && !(expected.getName().equals(AM + "ProcessRecord")
                && result.getType().getName().equals(AM + "psc.ProcessRecordInternal")
                && result.getType().isAssignableFrom(expected))) throw new NoSuchFieldException(name + " type");
        return result;
    }

    public Handler handler(Object ams) throws IllegalAccessException { return (Handler) handler.get(ams); }
    public Object hostOf(Object psr) throws IllegalAccessException { return psrApp.get(psr); }
    boolean timeoutPending(Object psr) throws IllegalAccessException { return pending != null && pending.getBoolean(psr); }

    /** Caller owns AMS. Only scalar evidence and the actual executing set are read. */
    ServiceExecutionIndex.Row capture(Object ams, Object service) throws IllegalAccessException {
        if (!app.getDeclaringClass().isInstance(service)) return null;
        Object owner = app.get(service);
        if (owner == null || killed.getBoolean(owner) || thread.get(owner) == null) return null;
        Object psr = processServices.get(owner);
        Object values = constants != null ? constants.get(ams) : null;
        long duration = ((Number) (foreground.getBoolean(psr) ? timeout : backgroundTimeout).get(values)).longValue();
        if (duration <= 0) throw new IllegalStateException("Invalid service timeout");
        boolean timeoutIsPending = pending != null && pending.getBoolean(psr);
        return new ServiceExecutionIndex.Row(service, owner, pid.getInt(owner), uid.getInt(owner),
                nesting.getInt(service),
                start.getLong(service), duration, timeoutIsPending);
    }

    boolean snapshot(Object raw, java.util.function.Predicate<Object> visitor) throws IllegalAccessException {
        Object psr = processServices.get(raw);
        ArraySet<?> set = (ArraySet<?>) executing.get(psr);
        for (int i = 0; i < set.size(); i++) if (!visitor.test(set.valueAt(i))) return false;
        return true;
    }
}
