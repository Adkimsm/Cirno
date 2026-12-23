package io.github.adkimsm.cirno.hooks.android.audio;

import java.lang.reflect.Method;
import java.util.Arrays;

/** Exact platform contracts, not a name/argument-count fallback. */
final class MediaHookSignatures {
    private MediaHookSignatures() {}

    static boolean isDispatch(Method method) {
        return matches(method, "dispatchMediaKeyEventLocked", void.class,
                "java.lang.String", "int", "int", "boolean", "android.view.KeyEvent", "boolean");
    }

    static boolean isHolderSend(Method method) {
        // OEMs can backport the service/caller contract without changing the SDK level.
        return matches(method, "send", boolean.class, "android.content.Context",
                    "android.view.KeyEvent", "com.android.server.media.MediaSessionService",
                    "java.lang.String", "int", "int", "java.lang.String", "int",
                    "android.app.PendingIntent$OnFinished", "android.os.Handler")
                || matches(method, "send", boolean.class, "android.content.Context",
                    "android.view.KeyEvent", "com.android.server.media.MediaSessionService",
                    "java.lang.String", "int", "int", "java.lang.String", "int",
                    "android.app.PendingIntent$OnFinished", "android.os.Handler", "long")
                || matches(method, "send", boolean.class, "android.content.Context",
                    "android.view.KeyEvent", "java.lang.String", "int",
                    "android.app.PendingIntent$OnFinished", "android.os.Handler", "long");
    }

    static boolean isSessionButton(Method method) {
        return matches(method, "sendMediaButton", boolean.class, "java.lang.String", "int", "int",
                "boolean", "android.view.KeyEvent", "int", "android.os.ResultReceiver");
    }

    static boolean isControl(Method method, boolean controller) {
        if (method.getName().equals("sendMediaButton")) {
            return controller
                    ? matches(method, "sendMediaButton", boolean.class,
                            "java.lang.String", "android.view.KeyEvent")
                    : isSessionButton(method) || matches(method, "sendMediaButton", boolean.class,
                            "java.lang.String", "int", "int", "boolean", "android.view.KeyEvent");
        }
        String[] tail = switch (method.getName()) {
            case "play", "next", "previous" -> new String[0];
            case "playFromMediaId", "playFromSearch" -> new String[]{"java.lang.String", "android.os.Bundle"};
            case "playFromUri" -> new String[]{"android.net.Uri", "android.os.Bundle"};
            case "seekTo" -> new String[]{"long"};
            default -> null;
        };
        if (tail == null)
            return false;
        String[] prefix = controller ? new String[]{"java.lang.String"}
                : new String[]{"java.lang.String", "int", "int"};
        String[] parameters = Arrays.copyOf(prefix, prefix.length + tail.length);
        System.arraycopy(tail, 0, parameters, prefix.length, tail.length);
        return matches(method, method.getName(), void.class, parameters);
    }

    private static boolean matches(Method method, String name, Class<?> result, String... parameters) {
        return method.getName().equals(name) && method.getReturnType() == result
                && Arrays.equals(Arrays.stream(method.getParameterTypes()).map(Class::getName).toArray(), parameters);
    }
}
