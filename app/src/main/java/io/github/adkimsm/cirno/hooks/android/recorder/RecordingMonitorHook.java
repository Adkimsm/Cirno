package io.github.adkimsm.cirno.hooks.android.recorder;

import android.media.AudioRecordingConfiguration;
import android.os.Binder;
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
import io.github.adkimsm.cirno.services.RecordingAdapter;
import io.github.adkimsm.cirno.services.RecordingEvidence;
import io.github.adkimsm.cirno.services.RecordingIndex;
import io.github.adkimsm.cirno.services.RecordingRequestScope;
import io.github.adkimsm.cirno.utils.SystemChecker;

/** All required observer boundaries install as one adapter, or none becomes ready. */
public final class RecordingMonitorHook extends MethodHook {
    private RecordingAdapter adapter;
    private java.lang.reflect.Field audioMonitor;
    private Method audioTrackRecorder;
    private boolean monitorTrackInstalled;
    private int requiredHandleCount;
    private Method errorRegistration;
    private volatile Object errorSource;
    private volatile boolean observersInstalled;
    private boolean skipOwnedQueries;
    private static final List<String> METHODS = List.of("trackRecorder", "updateSnapshot",
            "dispatchCallbacks", "onAudioServerDied");

    public RecordingMonitorHook(ClassLoader loader) { super(loader); }

    @Override protected HookTarget[] getTargets() throws Throwable {
        int sdk = Build.VERSION.SDK_INT;
        if (!RecordingAdapter.supported(sdk)) return new HookTarget[0];
        adapter = new RecordingAdapter(classLoader);
        Class<?> monitor = Class.forName(RecordingAdapter.MONITOR, false, classLoader);
        Class<?> audio = Class.forName(RecordingAdapter.AUDIO_SERVICE, false, classLoader);
        audioMonitor = audio.getDeclaredField("mRecordMonitor");
        if (audioMonitor.getType() != monitor) throw new IllegalStateException("Audio recording monitor type");
        audioMonitor.setAccessible(true);
        Method[] audioTracks = Arrays.stream(audio.getDeclaredMethods())
                .filter(method -> RecordingAdapter.signature(method, "trackRecorder")).toArray(Method[]::new);
        if (audioTracks.length > 1) throw new IllegalStateException("AudioService trackRecorder signature");
        audioTrackRecorder = audioTracks.length == 0 ? null : audioTracks[0];
        Method[] declared = monitor.getDeclaredMethods();
        List<Method> methods = new ArrayList<>();
        for (String name : METHODS) {
            Method[] matches = Arrays.stream(declared)
                    .filter(method -> RecordingAdapter.signature(method, name)).toArray(Method[]::new);
            if (name.equals("trackRecorder")) monitorTrackInstalled = matches.length == 1;
            if (matches.length == 0 && name.equals("trackRecorder")) {
                if (audioTrackRecorder == null)
                    throw new IllegalStateException("No recorder tracking entry point");
                matches = new Method[]{audioTrackRecorder};
            }
            if (matches.length == 0 && name.equals("onAudioServerDied")) {
                var field = audio.getDeclaredField("mRecordMonitor");
                if (field.getType() != monitor) throw new IllegalStateException("Audio recording monitor type");
                Class<?> system = Class.forName("android.media.AudioSystem", false, classLoader);
                Class<?> callback = Class.forName("android.media.AudioSystem$ErrorCallback", false, classLoader);
                errorRegistration = system.getDeclaredMethod("setErrorCallback", callback);
                if (errorRegistration.getReturnType() != void.class || !XposedInstance.deoptimize(errorRegistration))
                    throw new IllegalStateException("Audio error callback contract");
                methods.add(errorRegistration);
                continue;
            }
            if (matches.length != 1)
                throw new IllegalStateException("SDK " + sdk + " recorder signature: " + name
                        + ", matches=" + matches.length);
            if (!XposedInstance.deoptimize(matches[0]))
                throw new IllegalStateException("SDK " + sdk + " recorder deopt failed: " + matches[0]);
            methods.add(matches[0]);
        }
        if (monitorTrackInstalled && audioTrackRecorder != null && !methods.contains(audioTrackRecorder)) {
            if (!XposedInstance.deoptimize(audioTrackRecorder))
                throw new IllegalStateException("AudioService trackRecorder deopt failed: " + audioTrackRecorder);
            methods.add(audioTrackRecorder);
        }
        requiredHandleCount = methods.size();
        return methods.stream().map(method -> HookTarget.resolve(
                method.getDeclaringClass().getName() + "#" + method.getName(),
                loader -> List.of(method), executable -> switch (method.getName()) {
                    case "trackRecorder" -> track(method == audioTrackRecorder);
                    case "updateSnapshot" -> update();
                    case "setErrorCallback" -> new CakeHooker.Callback() {
                        @Override public void call(CakeHooker.AfterHookCallback callback) {
                            if (callback.throwable == null) installErrorCallback(callback.getArgs()[0]);
                        }
                    };
                    default -> new CakeHooker.Callback() {
                        @Override public void call(CakeHooker.AfterHookCallback callback) {
                            if (callback.throwable != null) return;
                            if (method.getName().equals("onAudioServerDied"))
                                RecordingEvidence.audioServerDied(callback.getThisObject());
                            else if (callback.getArgs()[0] != null)
                                RecordingEvidence.changed(callback.getThisObject());
                        }
                    };
                })).toArray(HookTarget[]::new);
    }

    CakeHooker.ReplacementCallback track(boolean audioServiceEntry) {
        return chain -> {
            long expected = RecordingEvidence.generation();
            RecordingIndex.Owner owner = null;
            int uid = -1;
            try {
                uid = Binder.getCallingUid();
                owner = RecordingEvidence.owner(uid, Binder.getCallingPid());
            }
            catch (Throwable error) { Diagnostics.warn("录音调用方采集失败", error); }
            Object result = chain.proceed();
            try {
                if (result instanceof Integer id && id != -1) {
                    Object monitor = audioServiceEntry ? audioMonitor.get(chain.getThisObject())
                            : chain.getThisObject();
                    if (audioServiceEntry && monitorTrackInstalled) {
                        RecordingEvidence.monitorAvailable(monitor);
                    } else {
                        List<?> states = adapter.states(monitor);
                        synchronized (states) {
                            Object state = adapter.find(states, id, null);
                            if (state != null) RecordingEvidence.tracked(monitor,
                                    adapter.capture(state), owner, uid, expected);
                        }
                    }
                }
            } catch (Throwable error) { RecordingEvidence.captureFailed("trackRecorder", error); }
            return result;
        };
    }

    CakeHooker.ReplacementCallback update() {
        return chain -> {
            // If the contract cannot be read, run the original once, without new evidence.
            List<?> states;
            try { states = adapter.states(chain.getThisObject()); }
            catch (Throwable error) {
                Diagnostics.warn("录音 updateSnapshot 状态列表读取失败", error);
                return chain.proceed();
            }
            synchronized (states) {
                Object before = null;
                int event = -1, riid = -1;
                AudioRecordingConfiguration config = null;
                long expected = RecordingEvidence.generation();
                try {
                    event = (int) chain.getArgs().get(0);
                    riid = (int) chain.getArgs().get(1);
                    config = (AudioRecordingConfiguration) chain.getArgs().get(2);
                    before = adapter.find(states, riid, config);
                } catch (Throwable error) { RecordingEvidence.captureFailed("updateSnapshot 前置采集", error); }
                Object result = chain.proceed();
                try {
                    if (event >= 0 && event <= 3) {
                        Object after = adapter.find(states, riid, config);
                        RecordingEvidence.updated(chain.getThisObject(), before,
                                after == null ? null : adapter.capture(after), event, riid,
                                config != null, RecordingRequestScope.current(), expected);
                    }
                } catch (Throwable error) { Diagnostics.warn("录音 updateSnapshot 后置采集失败", error); }
                return result;
            }
        };
    }

    @Override protected void onHooked() {
        if (getInstalledHandleCount() == requiredHandleCount) {
            observersInstalled = true;
            try { skipOwnedQueries = !SystemChecker.isSamsung(classLoader); }
            catch (Throwable error) {
                Diagnostics.warn("录音跳过查包检测失败", error);
                skipOwnedQueries = false;
            }
            if (errorRegistration == null) RecordingEvidence.ready(adapter, skipOwnedQueries);
            else try {
                // Reuse the actual callback after hot reload; anonymous class numbers vary by build.
                var fields = Arrays.stream(errorRegistration.getDeclaringClass().getDeclaredFields())
                        .filter(field -> java.lang.reflect.Modifier.isStatic(field.getModifiers())
                                && field.getType() == errorRegistration.getParameterTypes()[0]).collect(Collectors.toList());
                if (fields.size() != 1) throw new IllegalStateException("Audio error callback storage");
                fields.get(0).setAccessible(true);
                installErrorCallback(fields.get(0).get(null));
            } catch (ReflectiveOperationException | RuntimeException error) { Log.e("Recording error callback unavailable", error); }
        }
        else {
            Log.e("RecordingMonitorHook 必需入口安装不完整: " + getInstalledHandleCount() + "/" + requiredHandleCount);
            unhook();
        }
    }

    private void installErrorCallback(Object source) {
        if (source == null || !isActive()) return;
        errorSource = source;
        if (!observersInstalled) return;
        try {
            Class<?> audio = Class.forName(RecordingAdapter.AUDIO_SERVICE, false, classLoader);
            var owners = Arrays.stream(source.getClass().getDeclaredFields())
                    .filter(field -> field.getType() == audio && !java.lang.reflect.Modifier.isStatic(field.getModifiers())).collect(Collectors.toList());
            if (owners.size() != 1) throw new IllegalStateException("Audio error callback owner");
            var owner = owners.get(0);
            owner.setAccessible(true);
            var monitor = audio.getDeclaredField("mRecordMonitor");
            monitor.setAccessible(true);
            Method error = source.getClass().getDeclaredMethod("onError", int.class);
            if (error.getReturnType() != void.class || !XposedInstance.deoptimize(error))
                throw new IllegalStateException("Audio error callback signature");
            if (!isTargetHooked(error) && registerHook(error, error, new CakeHooker.Callback() {
                @Override public void call(CakeHooker.AfterHookCallback callback) {
                    if (!isActive() || callback.throwable != null || callback.getThisObject() != errorSource
                            || !Integer.valueOf(100).equals(callback.getArgs()[0])) return; // AUDIO_STATUS_SERVER_DIED
                    try { RecordingEvidence.audioServerDied(monitor.get(owner.get(callback.getThisObject()))); }
                    catch (ReflectiveOperationException error) { RecordingEvidence.captureFailed("audioServerDied", error); }
                }
            }) == null) return;
            RecordingEvidence.ready(adapter, skipOwnedQueries);
        } catch (ReflectiveOperationException | RuntimeException error) { Log.e("Recording error callback installation failed", error); }
    }

    @Override protected void onUnhooked() { observersInstalled = false; errorSource = null; RecordingEvidence.stopForHotReload(); }
}
