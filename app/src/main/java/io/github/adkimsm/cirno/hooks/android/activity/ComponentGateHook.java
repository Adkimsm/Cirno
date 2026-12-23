package io.github.adkimsm.cirno.hooks.android.activity;

import java.lang.reflect.Method;
import java.util.List;
import java.util.function.Supplier;

import io.github.libxposed.api.XposedInterface;
import io.github.adkimsm.cirno.framework.HookTarget;
import io.github.adkimsm.cirno.framework.MethodHook;
import io.github.adkimsm.cirno.framework.XposedInstance;
import io.github.adkimsm.cirno.reflect.CakeHooker;
import io.github.adkimsm.cirno.reflect.CakeReflection;
import io.github.adkimsm.cirno.services.BackgroundStartRuntime;

/** The outer catcher is installed first and removed last. It is inert until runtime activation. */
abstract class ComponentGateHook extends MethodHook {
    private final long epoch = BackgroundStartRuntime.currentEpoch();
    private volatile boolean installed;

    ComponentGateHook(ClassLoader loader) { super(loader); }

    @Override protected final boolean isReady() {
        return installed && BackgroundStartRuntime.currentEpoch() == epoch
                && BackgroundStartRuntime.currentState() != BackgroundStartRuntime.State.STOPPING
                && BackgroundStartRuntime.currentState() != BackgroundStartRuntime.State.STOPPED;
    }
    @Override protected final boolean unhookInReverseOrder() { return true; }
    @Override protected final void onUnhooked() { installed = false; }

    final boolean enforcing() { return installed && BackgroundStartRuntime.isReady(epoch); }

    final HookTarget outer(Method method, CakeHooker.ReplacementCallback callback) {
        return HookTarget.resolve(method.getName(), ignored -> List.of(method), ignored -> callback);
    }

    final void installInner(Boundary... boundaries) {
        for (Boundary boundary : boundaries) {
            if (registerHook(boundary.method, boundary.method, boundary.callback, boundary.passthrough
                    ? XposedInterface.ExceptionMode.PASSTHROUGH : null) == null) {
                io.github.adkimsm.cirno.log.Log.e(getClass().getSimpleName() + " 必需内层入口未安装: " + boundary.method);
                unhook();
                return;
            }
        }
        installed = true;
        if (!isActive()) installed = false;
    }

    final Method method(String owner, String name, Object returns, Object... arguments) {
        Class<?> type = CakeReflection.findClass(owner, classLoader);
        Method method = CakeReflection.findMethodExact(type, name, arguments);
        if (method.getReturnType() != type(returns)) throw new IllegalStateException("Unexpected return: " + method);
        return method;
    }

    final Method methodWithFallback(String owner, String name, Object returns, Object[]... candidates) {
        Class<?> ownerType = CakeReflection.findClass(owner, classLoader);
        Method found = null;
        for (Object[] arguments : candidates) {
            found = CakeReflection.findMethodExactIfExists(ownerType, name, arguments);
            if (found != null) break;
        }
        if (found == null) found = CakeReflection.findMethodExact(ownerType, name, candidates[0]);
        // Some builds expose the concrete PendingIntentRecord instead of IIntentSender.
        if (!type(returns).isAssignableFrom(found.getReturnType()))
            throw new IllegalStateException("Unexpected return: " + found);
        return found;
    }

    final void requireField(String owner, String name, Object fieldType) {
        var field = CakeReflection.findField(CakeReflection.findClass(owner, classLoader), name);
        if (!type(fieldType).isAssignableFrom(field.getType()))
            throw new IllegalStateException("Unexpected field type: " + field);
    }

    private Class<?> type(Object type) {
        return type instanceof Class<?> cls ? cls : CakeReflection.findClass((String) type, classLoader);
    }

    static void deopt(Method method) {
        if (!XposedInstance.deoptimize(method)) throw new IllegalStateException("Cannot deoptimize " + method);
    }

    record Boundary(Method method, CakeHooker.ReplacementCallback callback, boolean passthrough) {}

    static Object withRefusal(XposedInterface.Chain chain, Object scope, Supplier<Object> onRefusal)
            throws Throwable {
        try {
            return chain.proceed();
        } catch (Refusal refusal) {
            if (scope == null || refusal.scope != scope) throw refusal;
            return onRefusal.get();
        }
    }

    static final class Refusal extends RuntimeException {
        final Object scope;

        Refusal(Object scope) {
            super(null, null, false, false);
            this.scope = scope;
        }
    }
}
