package nep.timeline.cirno.hooks.android.recorder;

import android.media.AudioRecordingConfiguration;
import android.os.Binder;
import android.os.Build;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import nep.timeline.cirno.framework.HookTarget;
import nep.timeline.cirno.framework.MethodHook;
import nep.timeline.cirno.framework.XposedInstance;
import nep.timeline.cirno.log.Log;
import nep.timeline.cirno.reflect.CakeHooker;
import nep.timeline.cirno.services.RecordingAdapter;
import nep.timeline.cirno.services.RecordingEvidence;
import nep.timeline.cirno.services.RecordingIndex;
import nep.timeline.cirno.services.RecordingRequestScope;

/** All required observer boundaries install as one adapter, or none becomes ready. */
public final class RecordingMonitorHook extends MethodHook {
    private RecordingAdapter adapter;
    private static final List<String> METHODS = List.of("trackRecorder", "updateSnapshot",
            "dispatchCallbacks", "onAudioServerDied");

    public RecordingMonitorHook(ClassLoader loader) { super(loader); }

    @Override protected HookTarget[] getTargets() throws Throwable {
        int sdk = Build.VERSION.SDK_INT;
        if (!RecordingAdapter.supported(sdk)) {
            Log.w("录音可信配置 SDK " + sdk + " UNVERIFIED");
            return new HookTarget[0];
        }
        adapter = new RecordingAdapter(classLoader);
        Class<?> monitor = Class.forName(RecordingAdapter.MONITOR, false, classLoader);
        Method[] declared = monitor.getDeclaredMethods();
        List<Method> methods = new ArrayList<>();
        for (String name : METHODS) {
            Method[] matches = Arrays.stream(declared)
                    .filter(method -> RecordingAdapter.signature(method, name)).toArray(Method[]::new);
            if (matches.length != 1)
                throw new IllegalStateException("SDK " + sdk + " recorder signature: " + name
                        + ", matches=" + matches.length);
            if (!XposedInstance.deoptimize(matches[0]))
                throw new IllegalStateException("SDK " + sdk + " recorder deopt failed: " + matches[0]);
            methods.add(matches[0]);
        }
        return methods.stream().map(method -> HookTarget.resolve(method.toString(),
                loader -> List.of(method), executable -> switch (method.getName()) {
                    case "trackRecorder" -> track();
                    case "updateSnapshot" -> update();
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

    CakeHooker.ReplacementCallback track() {
        return chain -> {
            long expected = RecordingEvidence.generation();
            RecordingIndex.Owner owner = null;
            int uid = -1;
            try {
                uid = Binder.getCallingUid();
                owner = RecordingEvidence.owner(uid, Binder.getCallingPid());
            }
            catch (Throwable ignored) { }
            Object result = chain.proceed();
            try {
                if (result instanceof Integer id && id != -1) {
                    List<?> states = adapter.states(chain.getThisObject());
                    synchronized (states) {
                        Object state = adapter.find(states, id, null);
                        if (state != null) RecordingEvidence.tracked(chain.getThisObject(),
                                adapter.capture(state), owner, uid, expected);
                    }
                }
            } catch (Throwable ignored) { RecordingEvidence.captureFailed(); }
            return result;
        };
    }

    CakeHooker.ReplacementCallback update() {
        return chain -> {
            // If the contract cannot be read, run the original once, without new evidence.
            List<?> states;
            try { states = adapter.states(chain.getThisObject()); }
            catch (Throwable ignored) { return chain.proceed(); }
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
                } catch (Throwable ignored) { RecordingEvidence.captureFailed(); }
                Object result = chain.proceed();
                try {
                    if (event >= 0 && event <= 3) {
                        Object after = adapter.find(states, riid, config);
                        RecordingEvidence.updated(chain.getThisObject(), before,
                                after == null ? null : adapter.capture(after), event, riid,
                                config != null, RecordingRequestScope.current(), expected);
                    }
                } catch (Throwable ignored) { }
                return result;
            }
        };
    }

    @Override protected void onHooked() {
        if (getInstalledHandleCount() == METHODS.size()) RecordingEvidence.ready(adapter);
        else {
            Log.e("RecordingMonitorHook 必需入口安装不完整: " + getInstalledHandleCount() + "/" + METHODS.size());
            unhook();
        }
    }

    @Override protected void onUnhooked() { RecordingEvidence.stopForHotReload(); }
}
