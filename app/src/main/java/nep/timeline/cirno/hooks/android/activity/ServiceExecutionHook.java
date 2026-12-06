package nep.timeline.cirno.hooks.android.activity;

import android.os.Binder;
import android.os.Build;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

import io.github.libxposed.api.XposedInterface;
import nep.timeline.cirno.framework.HookTarget;
import nep.timeline.cirno.framework.MethodHook;
import nep.timeline.cirno.framework.XposedInstance;
import nep.timeline.cirno.log.Log;
import nep.timeline.cirno.reflect.CakeHooker;
import nep.timeline.cirno.services.ServiceExecutionAdapter;
import nep.timeline.cirno.services.ServiceExecutionEvidence;

/** Observation only: framework results, exceptions and lifecycle dispatches stay unchanged. */
public final class ServiceExecutionHook extends MethodHook {
    private final ThreadLocal<Caller> caller = new ThreadLocal<>();
    private ServiceExecutionEvidence evidence;
    private int required;

    public ServiceExecutionHook(ClassLoader loader) { super(loader); }

    @Override protected HookTarget[] getTargets() throws Throwable {
        int sdk = Build.VERSION.SDK_INT;
        if (!ServiceExecutionAdapter.supported(sdk)) {
            Log.w("服务执行保护 SDK " + sdk + " UNVERIFIED");
            return new HookTarget[0];
        }
        ServiceExecutionAdapter adapter = new ServiceExecutionAdapter(classLoader, sdk);
        List<HookTarget> targets = new ArrayList<>();
        // Deoptimize direct callers as well as the private observation points.
        for (var spec : ServiceExecutionAdapter.dispatchCallers(sdk)) {
            Method method = resolve(spec);
            if (!XposedInstance.deoptimize(method)) throw new IllegalStateException("deopt: " + spec);
            if (spec.name().equals("requestServiceBindingLocked")) {
                // unbindFinished can synchronously trigger rebind. Failure of that new
                // dispatch is internal cleanup, not the original client's acknowledgement.
                targets.add(HookTarget.resolve(method.toString(), ignored -> List.of(method),
                        executable -> (CakeHooker.ReplacementCallback) chain -> withCaller(caller, null, chain::proceed)));
            }
        }
        for (var spec : ServiceExecutionAdapter.specifications(sdk)) {
            Method method = resolve(spec);
            if (!XposedInstance.deoptimize(method)) throw new IllegalStateException("deopt: " + spec);
            targets.add(HookTarget.resolve(method.toString(), ignored -> List.of(method),
                    executable -> (CakeHooker.ReplacementCallback) chain -> intercept(spec, chain)));
        }
        evidence = new ServiceExecutionEvidence(adapter);
        required = targets.size();
        return targets.toArray(HookTarget[]::new);
    }

    private Method resolve(ServiceExecutionAdapter.Spec spec) throws ReflectiveOperationException {
        Class<?> type = Class.forName(spec.owner(), false, classLoader);
        for (Method method : type.getDeclaredMethods())
            if (ServiceExecutionAdapter.matches(method, spec)) return method;
        throw new NoSuchMethodException(spec.toString());
    }

    private Object intercept(ServiceExecutionAdapter.Spec spec, XposedInterface.Chain chain) throws Throwable {
        if (!evidence.acceptsEvents()) return chain.proceed();
        boolean publicAck = spec.owner().endsWith("ActivityManagerService");
        if (publicAck) {
            Caller current;
            try {
                current = new Caller(chain.getArgs().get(0), Binder.getCallingUid(), Binder.getCallingPid());
            } catch (Throwable ignored) { current = new Caller(null, -1, -1); }
            return withCaller(caller, current, chain::proceed);
        }
        String name = spec.name();
        if (name.equals("serviceProcessGoneLocked"))
            return withCaller(caller, null, () -> observe(chain,
                    () -> () -> evidence.serviceGone(chain.getArgs().get(0))));
        if (name.equals("bumpServiceExecutingLocked"))
            return observe(chain, () -> evidence.beforeBump(chain.getArgs().get(0)), true);
        return observe(chain, () -> {
            if (name.equals("scheduleServiceTimeoutIfNeededLocked")) {
                return evidence.beforeTimeoutChange(chain.getThisObject());
            }
            Object target = chain.getArgs().get(0);
            if (name.equals("killServicesLocked")) return () -> evidence.processGone(target);
            // Client-facing ActiveServices overloads are the platform callers of the actual
            // nesting decrement hook. Observe only that decrement, never both levels.
            if (!name.equals("serviceDoneExecutingLocked") || !spec.arguments().get(1).equals("boolean"))
                return null;
            Caller current = caller.get();
            if (current != null && current.token() != target) return null;
            return evidence.beforeDone(target, current != null, current == null ? -1 : current.uid(),
                    current == null ? -1 : current.pid());
        });
    }

    record Caller(Object token, int uid, int pid) {}

    @FunctionalInterface interface Original { Object call() throws Throwable; }

    static Object withCaller(ThreadLocal<Caller> slot, Caller current, Original original) throws Throwable {
        Caller previous = slot.get();
        if (current == null) slot.remove(); else slot.set(current);
        try { return original.call(); }
        finally { if (previous == null) slot.remove(); else slot.set(previous); }
    }

    @FunctionalInterface interface Observation {
        Runnable before() throws Throwable;
    }

    static Object observe(XposedInterface.Chain chain, Observation observation) throws Throwable {
        return observe(chain, observation, false);
    }

    static Object observe(XposedInterface.Chain chain, Observation observation, boolean successOnly) throws Throwable {
        Runnable after = null;
        try { after = observation.before(); }
        catch (Throwable ignored) { /* Instrumentation cannot replace platform behavior. */ }
        boolean success = false;
        try {
            Object result = chain.proceed();
            success = true;
            return result;
        } finally {
            if (after != null && (!successOnly || success)) {
                try { after.run(); }
                catch (Throwable ignored) { /* Preserve the original result or exception. */ }
            }
        }
    }

    @Override protected void onHooked() {
        if (getInstalledHandleCount() == required) evidence.install(); else unhook();
    }

    @Override protected void onUnhooked() { if (evidence != null) evidence.stop(); }
}
