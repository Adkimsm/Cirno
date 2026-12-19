package nep.timeline.cirno.hooks.android.recorder;

import android.os.Build;

import java.util.List;

import nep.timeline.cirno.reflect.CakeHooker;
import nep.timeline.cirno.framework.HookTarget;
import nep.timeline.cirno.framework.MethodHook;
import nep.timeline.cirno.framework.XposedInstance;
import nep.timeline.cirno.services.RecordingAdapter;
import nep.timeline.cirno.services.RecordingEvidence;
import nep.timeline.cirno.utils.SystemChecker;

public class ReleaseRecorderHook extends MethodHook {
    public ReleaseRecorderHook(ClassLoader classLoader) {
        super(classLoader, "跟踪录音释放");
    }

    @Override
    protected HookTarget[] getTargets() {
        boolean samsungAndroid17 = SystemChecker.isSamsung(classLoader) && Build.VERSION.SDK_INT >= 37;
        return new HookTarget[] {
                HookTarget.resolve("Recording releaseRecorder", loader -> {
                    Class<?> type = Class.forName(samsungAndroid17
                            ? RecordingAdapter.AUDIO_SERVICE : RecordingAdapter.MONITOR, false, loader);
                    var method = type.getDeclaredMethod("releaseRecorder", int.class);
                    if (!RecordingAdapter.signature(method, "releaseRecorder")
                            || (!samsungAndroid17 && !XposedInstance.deoptimize(method))) return List.of();
                    return List.of(method);
                }, executable -> new CakeHooker.Callback() {
            @Override
            public void call(CakeHooker.AfterHookCallback callback) {
                // The monitor's exact state removal owns cleanup, including RecorderDeathHandler.
                // OEM AudioService entry remains observed, but never guesses the owner UID.
                if (callback.throwable == null) RecordingEvidence.onSystemReady();
            }
        })
        };
    }

}
