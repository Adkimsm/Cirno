package io.github.adkimsm.cirno.hooks.android.location;

import android.os.Build;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;

import io.github.adkimsm.cirno.framework.HookTarget;
import io.github.adkimsm.cirno.framework.MethodHook;
import io.github.adkimsm.cirno.framework.XposedInstance;
import io.github.adkimsm.cirno.log.Log;
import io.github.adkimsm.cirno.log.Diagnostics;
import io.github.adkimsm.cirno.reflect.CakeHooker;
import io.github.adkimsm.cirno.reflect.CakeReflection;
import io.github.adkimsm.cirno.services.LocationEvidence;
import io.github.adkimsm.cirno.services.LocationRegistrationAdapter;

/** One adapter is ready only when added, removed and replacement boundaries all exist. */
public final class ProviderRegistrationHook extends MethodHook {
    private static final ThreadLocal<java.util.ArrayDeque<Object>> REPLACING =
            ThreadLocal.withInitial(java.util.ArrayDeque::new);

    static boolean isReplacingStackEmptyForTest() {
        return REPLACING.get().isEmpty();
    }
    public ProviderRegistrationHook(ClassLoader loader) { super(loader); }

    @Override protected HookTarget[] getTargets() throws Throwable {
        int sdk = Build.VERSION.SDK_INT;
        if (!LocationRegistrationAdapter.supported(sdk)) return new HookTarget[0];
        Class<?> manager = Class.forName(LocationRegistrationAdapter.LPM, false, classLoader);
        Class<?> registration = Class.forName(LocationRegistrationAdapter.REGISTRATION, false, classLoader);
        LocationRegistrationAdapter.findField(manager, "mName");
        LocationRegistrationAdapter.findField(manager, "mRegistrations");
        LocationRegistrationAdapter.findField(manager, sdk <= 33 ? "mLock" : "mMultiplexerLock");
        Class<?> listener = Class.forName(LocationRegistrationAdapter.LISTENER, false, classLoader);
        LocationRegistrationAdapter.verifyListener(listener);
        List<Method> methods = registrationMethods(manager, sdk, registration);
        // Calls can be inlined; a handle without deoptimization is not a supported boundary.
        for (Method method : methods)
            if (!XposedInstance.deoptimize(method))
                throw new IllegalStateException("SDK " + sdk + " location deopt failed: " + method);
        return methods.stream().map(method -> HookTarget.resolve(
                method.getDeclaringClass().getName() + "#" + method.getName(),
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

    static List<Method> registrationMethods(Class<?> manager, int sdk, Class<?> registration) {
        var methods = new ArrayList<Method>();
        for (String name : List.of("onRegistrationAdded", "onRegistrationRemoved", "onRegistrationReplaced")) {
            List<Method> matches = Arrays.stream(manager.getDeclaredMethods())
                    .filter(method -> method.getName().equals(name)
                            && LocationRegistrationAdapter.isEvent(method, sdk, registration)).collect(Collectors.toList());
            if (matches.isEmpty()) {
                Class<?> removable = CakeReflection.findClass(
                        "com.android.server.location.listeners.RemovableListenerRegistration", manager.getClassLoader());
                if (!removable.isAssignableFrom(registration)) throw new IllegalStateException("Location registration hierarchy");
                matches = Arrays.stream(manager.getDeclaredMethods())
                        .filter(method -> method.getName().equals(name)
                                && LocationRegistrationAdapter.isEvent(method, sdk, removable)).collect(Collectors.toList());
            }
            if (matches.size() != 1) throw new IllegalStateException("SDK " + sdk + " location registration signature: " + name);
            methods.add(matches.get(0));
        }
        return methods;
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
                } catch (Throwable error) {
                    // Evidence failure must never replace a successful platform result.
                    Diagnostics.warn("定位 registration 替换观察失败", error);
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
