package io.github.adkimsm.cirno.hooks.systemui.tile;

import java.lang.reflect.Method;

/** Structural checks shared by optimized and unoptimized SystemUI builds. */
final class TilePlatformMethods {
    static Method find(Class<?> owner, String name, Class<?> returns, Class<?>... parameters) {
        for (Method method : owner.getDeclaredMethods()) {
            if (method.getName().equals(name) && java.util.Arrays.equals(method.getParameterTypes(), parameters)
                    && (returns.isPrimitive() ? method.getReturnType() == returns
                    : returns.isAssignableFrom(method.getReturnType()))) {
                method.setAccessible(true);
                return method;
            }
        }
        return null;
    }

    static Method require(Class<?> owner, String name, Class<?> returns, Class<?>... parameters) {
        Method method = find(owner, name, returns, parameters);
        if (method == null) throw new IllegalStateException("Tile method unavailable: " + owner.getName() + "#" + name);
        return method;
    }

    static void requireServiceType(Class<?> declared, Class<?> service, Class<?> manager) {
        if (!service.isAssignableFrom(declared) || !declared.isAssignableFrom(manager))
            throw new IllegalStateException("Unexpected tile service type: " + declared.getName());
    }

    static boolean matchesSend(Object expectedService, Object actualService, Object expectedDialog, Object actualDialog) {
        return expectedService != null && expectedService == actualService
                && expectedDialog != null && expectedDialog == actualDialog;
    }

    private TilePlatformMethods() {}
}
