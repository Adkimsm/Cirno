package io.github.adkimsm.cirno.services;

import android.location.LocationRequest;
import android.os.IBinder;
import android.os.SystemClock;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import io.github.adkimsm.cirno.entity.AppRecord;
import io.github.adkimsm.cirno.virtuals.ProcessRecord;

/** Fixed AOSP location contracts. Reflection failures are uncertainty, not an empty system map. */
public final class LocationRegistrationAdapter {
    public static final String LMS = "com.android.server.location.LocationManagerService";
    public static final String LPM = "com.android.server.location.provider.LocationProviderManager";
    public static final String REGISTRATION = LPM + "$Registration";
    public static final String LISTENER = LPM + "$LocationListenerRegistration";
    private final int sdk;

    public LocationRegistrationAdapter(int sdk) {
        if (!supported(sdk)) throw new IllegalArgumentException("Unverified location SDK " + sdk);
        this.sdk = sdk;
    }

    public static boolean supported(int sdk) { return sdk >= 31; }

    public static boolean isEvent(Method method, int sdk, Class<?> registration) {
        if (!supported(sdk) || method.getReturnType() != void.class || method.isBridge()) return false;
        Class<?>[] expected = switch (method.getName()) {
            case "onRegistrationAdded", "onRegistrationRemoved" ->
                    new Class<?>[]{Object.class, registration};
            case "onRegistrationReplaced" -> sdk <= 33
                    ? new Class<?>[]{Object.class, registration, registration}
                    : new Class<?>[]{Object.class, registration, Object.class, registration};
            default -> new Class<?>[0];
        };
        return expected.length > 0 && java.util.Arrays.equals(expected, method.getParameterTypes());
    }

    public static Object field(Object object, String name) throws ReflectiveOperationException {
        Field field = findField(object.getClass(), name);
        return field.get(object);
    }

    public static Field findField(Class<?> type, String name) throws NoSuchFieldException {
        for (Class<?> current = type; current != null; current = current.getSuperclass()) {
            try {
                Field field = current.getDeclaredField(name);
                field.setAccessible(true);
                return field;
            } catch (NoSuchFieldException ignored) { }
        }
        throw new NoSuchFieldException(type.getName() + "." + name);
    }

    public static Method findMethod(Class<?> type, String name) throws NoSuchMethodException {
        for (Class<?> current = type; current != null; current = current.getSuperclass()) {
            try {
                Method method = current.getDeclaredMethod(name);
                method.setAccessible(true);
                return method;
            } catch (NoSuchMethodException ignored) { }
        }
        throw new NoSuchMethodException(name);
    }

    private static Object call(Object object, String name) throws ReflectiveOperationException {
        return findMethod(object.getClass(), name).invoke(object);
    }

    public static void verifyListener(Class<?> listener) throws ReflectiveOperationException {
        if (findField(listener, "mExpirationRealtimeMs").getType() != long.class
                || findMethod(listener, "getRequest").getReturnType() != LocationRequest.class)
            throw new IllegalStateException("Incompatible location listener contract: " + listener.getName());
        try {
            if (findMethod(listener, "isRegistered").getReturnType() != boolean.class)
                throw new IllegalStateException("isRegistered type");
        } catch (NoSuchMethodException inlined) {
            if (findField(listener, "mKey").getType() != Object.class
                    || findField(listener, "mListener").getType() != Object.class)
                throw new IllegalStateException("Incompatible registration fields");
        }
        try { findMethod(listener, "getIdentity"); }
        catch (NoSuchMethodException inlined) {
            if (!findField(listener, "mIdentity").getType().getName()
                    .equals("android.location.util.identity.CallerIdentity"))
                throw new IllegalStateException("Incompatible location identity");
        }
    }

    public static boolean registered(Object registration, Object key) throws ReflectiveOperationException {
        try { return Boolean.TRUE.equals(call(registration, "isRegistered")); }
        catch (NoSuchMethodException inlined) {
            return key != null && field(registration, "mKey") == key && field(registration, "mListener") != null;
        }
    }

    public static boolean continuous(String provider, long interval, boolean listenerType) {
        return listenerType && provider != null && !provider.equals("passive")
                && interval != Long.MAX_VALUE;
    }

    /** Called only at a registration callback or while holding the platform's actual locks. */
    public LocationRegistrationIndex.Entry capture(Object manager, Object key, Object registration)
            throws ReflectiveOperationException {
        if (!(key instanceof IBinder) || !registration.getClass().getName().equals(LISTENER))
            return null;
        String provider = (String) field(manager, "mName");
        LocationRequest request = (LocationRequest) call(registration, "getRequest");
        if (request == null || !continuous(provider, request.getIntervalMillis(), true)
                || !registered(registration, key)) return null;
        long expiresAt = (long) field(registration, "mExpirationRealtimeMs");
        if (expiresAt <= SystemClock.elapsedRealtime()) return null;
        Object identity;
        try { identity = call(registration, "getIdentity"); }
        catch (NoSuchMethodException inlined) { identity = field(registration, "mIdentity"); }
        int uid = (int) call(identity, "getUid");
        int pid = (int) call(identity, "getPid");
        int userId = (int) call(identity, "getUserId");
        String pkg = (String) call(identity, "getPackageName");
        AppRecord record = AppService.peek(pkg, userId);
        if (record == null || record.getUid() != uid || pid <= 0) return null;
        ProcessRecord process = null;
        for (ProcessRecord candidate : record.getProcessRecords()) {
            if (candidate.getPid() == pid && candidate.getRunningUid() == uid) {
                process = candidate;
                break;
            }
        }
        if (process == null) return null;
        return new LocationRegistrationIndex.Entry(manager, registration, key, provider, pkg,
                uid, pid, userId, expiresAt, record, record.getAppState(), process);
    }

    public List<?> managers(Object service) throws ReflectiveOperationException {
        Object managers = field(service, "mProviderManagers");
        if (!(managers instanceof java.util.concurrent.CopyOnWriteArrayList<?> list))
            throw new IllegalStateException("Unverified provider manager list");
        return List.copyOf(list);
    }

    public Object lock(Object manager) throws ReflectiveOperationException {
        return field(manager, sdk <= 33 ? "mLock" : "mMultiplexerLock");
    }

    /** Caller holds lock(manager); old LPM order is mLock -> mRegistrations. */
    public List<LocationRegistrationIndex.Entry> snapshot(Object manager)
            throws ReflectiveOperationException {
        Object map = field(manager, "mRegistrations");
        if (!(map instanceof Map<?, ?> registrations))
            throw new IllegalStateException("Unverified registration map");
        if (sdk <= 33) {
            synchronized (map) { return copy(manager, registrations); }
        }
        return copy(manager, registrations);
    }

    private List<LocationRegistrationIndex.Entry> copy(Object manager, Map<?, ?> registrations)
            throws ReflectiveOperationException {
        List<LocationRegistrationIndex.Entry> entries = new ArrayList<>();
        for (Map.Entry<?, ?> item : registrations.entrySet()) {
            LocationRegistrationIndex.Entry entry = capture(manager, item.getKey(), item.getValue());
            if (entry != null) entries.add(entry);
            if (entries.size() > LocationRegistrationIndex.CAPACITY)
                throw new IllegalStateException("Location snapshot capacity");
        }
        return entries;
    }
}
