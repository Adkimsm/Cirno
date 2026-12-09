package nep.timeline.cirno.hooks.android.location;

import android.os.Build;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

import nep.timeline.cirno.framework.HookTarget;
import nep.timeline.cirno.framework.MethodHook;
import nep.timeline.cirno.framework.XposedInstance;
import nep.timeline.cirno.log.Log;
import nep.timeline.cirno.reflect.CakeHooker;
import nep.timeline.cirno.services.LocationEvidence;
import nep.timeline.cirno.services.LocationRegistrationAdapter;

/** One adapter is ready only when added, removed and replacement boundaries all exist. */
public final class ProviderRegistrationHook extends MethodHook {
    private static final ThreadLocal<java.util.ArrayDeque<Object>> REPLACING =
            ThreadLocal.withInitial(java.util.ArrayDeque::new);
    public ProviderRegistrationHook(ClassLoader loader) { super(loader); }

    @Override protected HookTarget[] getTargets() throws Throwable {
        int sdk = Build.VERSION.SDK_INT;
        if (!LocationRegistrationAdapter.supported(sdk)) {
            Log.w("定位 provider registration SDK " + sdk + " UNVERIFIED");
            return new HookTarget[0];
        }
        Class<?> manager = Class.forName(LocationRegistrationAdapter.LPM, false, classLoader);
        Class<?> registration = Class.forName(LocationRegistrationAdapter.REGISTRATION, false, classLoader);
        LocationRegistrationAdapter.findField(manager, "mName");
        LocationRegistrationAdapter.findField(manager, "mRegistrations");
        LocationRegistrationAdapter.findField(manager, sdk <= 33 ? "mLock" : "mMultiplexerLock");
        Class<?> listener = Class.forName(LocationRegistrationAdapter.LISTENER, false, classLoader);
        if (LocationRegistrationAdapter.findField(listener, "mExpirationRealtimeMs").getType()
                != long.class || listener.getMethod("isRegistered").getReturnType() != boolean.class
                || listener.getMethod("getRequest").getReturnType() != android.location.LocationRequest.class)
            throw new IllegalStateException("SDK " + sdk + " incompatible location listener contract: " + listener.getName());
        List<Method> methods = new ArrayList<>();
        for (Method method : manager.getDeclaredMethods()) {
            if (LocationRegistrationAdapter.isEvent(method, sdk, registration)) methods.add(method);
        }
        for (String name : List.of("onRegistrationAdded", "onRegistrationRemoved", "onRegistrationReplaced")) {
            if (methods.stream().filter(method -> method.getName().equals(name)).count() != 1)
                throw new IllegalStateException("SDK " + sdk + " location registration signature: " + name);
        }
        // Calls can be inlined; a handle without deoptimization is not a supported boundary.
        for (Method method : methods)
            if (!XposedInstance.deoptimize(method))
                throw new IllegalStateException("SDK " + sdk + " location deopt failed: " + method);
        return methods.stream().map(method -> HookTarget.resolve(method.toString(),
                loader -> List.of(method), executable -> {
                    if (method.getName().equals("onRegistrationReplaced"))
                        return replacement(sdk);
                    return new CakeHooker.Callback() {
                        @Override public void call(CakeHooker.AfterHookCallback callback) {
                            if (callback.throwable != null || REPLACING.get().stream()
                                    .anyMatch(manager -> manager == callback.getThisObject())) return;
                            Object[] args = callback.getArgs();
                            switch (method.getName()) {
                                case "onRegistrationAdded" -> LocationEvidence.event(
                                        callback.getThisObject(), null, args[0], args[1]);
                                case "onRegistrationRemoved" -> LocationEvidence.event(
                                        callback.getThisObject(), args[1], null, null);
                            }
                        }
                    };
                })).toArray(HookTarget[]::new);
    }

    static CakeHooker.ReplacementCallback replacement(int sdk) {
        return chain -> {
            var stack = REPLACING.get();
            Object manager = chain.getThisObject();
            stack.push(manager);
            try {
                Object result = chain.proceed();
                try {
                    List<Object> args = chain.getArgs();
                    LocationEvidence.event(chain.getThisObject(), args.get(1),
                            args.get(sdk <= 33 ? 0 : 2), args.get(sdk <= 33 ? 2 : 3));
                } catch (Throwable ignored) {
                    // Evidence failure must never replace a successful platform result.
                }
                return result;
            } finally {
                stack.pop();
                if (stack.isEmpty()) REPLACING.remove();
            }
        };
    }

    @Override protected void onHooked() {
        if (getInstalledHandleCount() == 3) LocationEvidence.ready();
        else {
            Log.e("ProviderRegistrationHook 必需入口安装不完整: " + getInstalledHandleCount() + "/3");
            unhook();
        }
    }
}
