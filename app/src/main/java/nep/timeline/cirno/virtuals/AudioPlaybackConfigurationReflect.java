package nep.timeline.cirno.virtuals;

import android.media.AudioPlaybackConfiguration;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;

import nep.timeline.cirno.reflect.CakeReflection;

public class AudioPlaybackConfigurationReflect {
    public enum RouteState { POSITIVE, EMPTY, UNKNOWN }

    private final AudioPlaybackConfiguration instance;

    public AudioPlaybackConfigurationReflect(AudioPlaybackConfiguration audioRecordingConfiguration) {
        this.instance = audioRecordingConfiguration;
    }

    public int getPlayerInterfaceId() {
        return (int) CakeReflection.callMethod(this.instance, "getPlayerInterfaceId");
    }

    public int getClientUid() {
        return (int) CakeReflection.callMethod(this.instance, "getClientUid");
    }

    public int getClientPid() {
        return (int) CakeReflection.callMethod(this.instance, "getClientPid");
    }

    public int getPlayerType() {
        return (int) CakeReflection.callMethod(this.instance, "getPlayerType");
    }

    public int getPlayerState() {
        return (int) CakeReflection.callMethod(this.instance, "getPlayerState");
    }

    public Boolean isActive() {
        Object value = CakeReflection.callMethod(this.instance, "isActive");
        return value instanceof Boolean ? (Boolean) value : null;
    }

    /** Returns {usage, contentType}, or null when audio attributes are unreadable. */
    public int[] getUsageAndContentType() {
        try {
            Object attributes = CakeReflection.callMethod(this.instance, "getAudioAttributes");
            if (attributes == null)
                return null;
            Object usage = CakeReflection.callMethod(attributes, "getUsage");
            Object contentType = CakeReflection.callMethod(attributes, "getContentType");
            if (!(usage instanceof Integer) || !(contentType instanceof Integer))
                return null;
            return new int[]{(Integer) usage, (Integer) contentType};
        } catch (Throwable ignored) {
            return null;
        }
    }

    /** null means this platform exposes no reliable output-route evidence for this config. */
    public Boolean hasOutputRoute() {
        RouteState state = routeState();
        return switch (state) {
            case POSITIVE -> Boolean.TRUE;
            case EMPTY -> Boolean.FALSE;
            case UNKNOWN -> null;
        };
    }

    public RouteState routeState() {
        return readRouteState(instance);
    }

    /** Pure field classifier used by tests and by the reflection adapter. */
    public static RouteState classifyDeviceIds(Object value) {
        if (value instanceof int[] ids) {
            for (int id : ids) {
                if (id > 0)
                    return RouteState.POSITIVE;
            }
            return RouteState.EMPTY;
        }
        if (value instanceof Integer id) {
            return id > 0 ? RouteState.POSITIVE : RouteState.EMPTY;
        }
        return RouteState.UNKNOWN;
    }

    /**
     * Reads route evidence without holding framework locks. Field parsing is cached per class;
     * instances, device objects and arrays are never cached.
     */
    public static RouteState readRouteState(Object config) {
        if (config == null)
            return RouteState.UNKNOWN;
        Accessor accessor = ACCESSOR.get(config.getClass());
        RouteState fieldState = readFieldState(config, accessor);
        if (fieldState == null) {
            RouteState legacy = readLegacyRoute(config, accessor);
            return legacy == null ? RouteState.UNKNOWN : legacy;
        }
        RouteState legacy = readLegacyRoute(config, accessor);
        if (fieldState == RouteState.POSITIVE) {
            // Positive IDs can outlive a disconnected device. Without device evidence keep the
            // existing device-info resolution as the final authority.
            return legacy == null ? RouteState.UNKNOWN : legacy;
        }
        // Explicit empty/invalid IDs are reliable; a conflicting positive device list wins.
        return legacy != null ? legacy : RouteState.EMPTY;
    }

    private static RouteState readFieldState(Object config, Accessor accessor) {
        if (accessor.deviceIdsField != null) {
            try {
                Object value = accessor.deviceIdsField.get(config);
                RouteState state = classifyDeviceIds(value);
                if (state != RouteState.UNKNOWN)
                    return state;
            } catch (Throwable ignored) {
                return null;
            }
        }
        if (accessor.deviceIdField != null) {
            try {
                Object value = accessor.deviceIdField.get(config);
                RouteState state = classifyDeviceIds(value);
                if (state != RouteState.UNKNOWN)
                    return state;
            } catch (Throwable ignored) {
                return null;
            }
        }
        return null;
    }

    private static RouteState readLegacyRoute(Object config, Accessor accessor) {
        boolean readable = false;
        if (accessor.deviceInfosMethod != null) {
            try {
                Object value = accessor.deviceInfosMethod.invoke(config);
                readable = true;
                if (value instanceof List<?> devices)
                    return devices.isEmpty() ? RouteState.EMPTY : RouteState.POSITIVE;
            } catch (Throwable ignored) {
                return RouteState.UNKNOWN;
            }
        }
        if (accessor.deviceInfoMethod != null) {
            try {
                Object value = accessor.deviceInfoMethod.invoke(config);
                readable = true;
                return value != null ? RouteState.POSITIVE : RouteState.EMPTY;
            } catch (Throwable ignored) {
                return RouteState.UNKNOWN;
            }
        }
        return readable ? RouteState.EMPTY : null;
    }

    private static final ClassValue<Accessor> ACCESSOR = new ClassValue<>() {
        @Override
        protected Accessor computeValue(Class<?> type) {
            return new Accessor(type);
        }
    };

    private static final class Accessor {
        private final Field deviceIdsField;
        private final Field deviceIdField;
        private final Method deviceInfosMethod;
        private final Method deviceInfoMethod;

        private Accessor(Class<?> type) {
            deviceIdsField = findField(type, "mDeviceIds", int[].class);
            deviceIdField = findField(type, "mDeviceId", int.class);
            deviceInfosMethod = findMethod(type, "getAudioDeviceInfos");
            deviceInfoMethod = findMethod(type, "getAudioDeviceInfo");
        }

        private static Field findField(Class<?> type, String name, Class<?> expected) {
            for (Class<?> current = type; current != null && current != Object.class;
                 current = current.getSuperclass()) {
                try {
                    Field field = current.getDeclaredField(name);
                    if (field.getType() != expected)
                        return null;
                    field.setAccessible(true);
                    return field;
                } catch (NoSuchFieldException ignored) {
                } catch (Throwable ignored) {
                    return null;
                }
            }
            return null;
        }

        private static Method findMethod(Class<?> type, String name) {
            for (Class<?> current = type; current != null && current != Object.class;
                 current = current.getSuperclass()) {
                try {
                    Method method = current.getDeclaredMethod(name);
                    method.setAccessible(true);
                    return method;
                } catch (NoSuchMethodException ignored) {
                } catch (Throwable ignored) {
                    return null;
                }
            }
            return null;
        }
    }
}
