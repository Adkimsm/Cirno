package nep.timeline.cirno.services;

import android.media.AudioRecordingConfiguration;
import android.os.IBinder;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

/** Fixed RecordingActivityMonitor contract shared by AOSP SDK 31 through 36. */
public final class RecordingAdapter {
    public static final String MONITOR = "com.android.server.audio.RecordingActivityMonitor";
    public static final String AUDIO_SERVICE = "com.android.server.audio.AudioService";
    private final Field states, riid, death, active, config, token;
    private final Method clientUid, clientPort;

    public RecordingAdapter(ClassLoader loader) throws ReflectiveOperationException {
        Class<?> monitor = Class.forName(MONITOR, false, loader);
        Class<?> state = Class.forName(MONITOR + "$RecordingState", false, loader);
        Class<?> handler = Class.forName(MONITOR + "$RecorderDeathHandler", false, loader);
        states = field(monitor, "mRecordStates", List.class);
        riid = field(state, "mRiid", int.class);
        death = field(state, "mDeathHandler", handler);
        active = field(state, "mIsActive", boolean.class);
        config = field(state, "mConfig", AudioRecordingConfiguration.class);
        token = field(handler, "mRecorderToken", IBinder.class);
        clientUid = AudioRecordingConfiguration.class.getMethod("getClientUid");
        clientPort = AudioRecordingConfiguration.class.getMethod("getClientPortId");
        if (clientUid.getReturnType() != int.class || clientPort.getReturnType() != int.class)
            throw new NoSuchMethodException("Recording owner types");
    }

    public static boolean supported(int sdk) { return sdk >= 31 && sdk <= 36; }

    public static boolean signature(Method method, String name) {
        Class<?>[] args = switch (name) {
            case "trackRecorder" -> new Class<?>[]{IBinder.class};
            case "recorderEvent" -> new Class<?>[]{int.class, int.class};
            case "releaseRecorder" -> new Class<?>[]{int.class};
            case "updateSnapshot" -> new Class<?>[]{int.class, int.class, AudioRecordingConfiguration.class};
            case "dispatchCallbacks" -> new Class<?>[]{List.class};
            case "onAudioServerDied" -> new Class<?>[0];
            default -> null;
        };
        Class<?> result = switch (name) {
            case "trackRecorder" -> int.class;
            case "updateSnapshot" -> List.class;
            default -> void.class;
        };
        return args != null && method.getName().equals(name) && !method.isBridge()
                && method.getReturnType() == result
                && java.util.Arrays.equals(args, method.getParameterTypes());
    }

    private static Field field(Class<?> type, String name, Class<?> expected)
            throws ReflectiveOperationException {
        Field field = type.getDeclaredField(name);
        if (field.getType() != expected) throw new NoSuchFieldException(name + " type");
        field.setAccessible(true);
        return field;
    }

    public List<?> states(Object monitor) throws IllegalAccessException {
        return (List<?>) states.get(monitor);
    }

    /** Caller holds the actual mRecordStates lock. No service calls, PM, or AppRecord locks. */
    public RecordingIndex.Row capture(Object state) throws ReflectiveOperationException {
        AudioRecordingConfiguration configuration = (AudioRecordingConfiguration) config.get(state);
        Object handler = death.get(state);
        return new RecordingIndex.Row(state, riid.getInt(state),
                handler == null ? null : token.get(handler),
                configuration == null ? -1 : (int) clientUid.invoke(configuration),
                configuration == null ? -1 : (int) clientPort.invoke(configuration),
                active.getBoolean(state), configuration != null && configuration.isClientSilenced(),
                configuration != null);
    }

    public Object find(List<?> list, int id, AudioRecordingConfiguration configuration)
            throws ReflectiveOperationException {
        int port = configuration == null ? -1 : (int) clientPort.invoke(configuration);
        for (Object state : list) {
            if (id != -1 ? riid.getInt(state) == id
                    : death.get(state) == null && capture(state).port() == port) return state;
        }
        return null;
    }

    public List<RecordingIndex.Row> snapshot(Object monitor) throws ReflectiveOperationException {
        List<?> list = states(monitor);
        synchronized (list) {
            if (list.size() > RecordingIndex.CAPACITY)
                throw new IllegalStateException("Recording snapshot capacity");
            List<RecordingIndex.Row> rows = new ArrayList<>();
            for (Object state : list) rows.add(capture(state));
            return rows;
        }
    }
}
