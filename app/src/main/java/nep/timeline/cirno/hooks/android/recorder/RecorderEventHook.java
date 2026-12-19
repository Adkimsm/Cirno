package nep.timeline.cirno.hooks.android.recorder;

import android.os.Binder;
import android.os.Build;

import java.util.List;

import nep.timeline.cirno.reflect.CakeHooker;
import nep.timeline.cirno.log.Diagnostics;
import nep.timeline.cirno.framework.HookTarget;
import nep.timeline.cirno.framework.MethodHook;
import nep.timeline.cirno.framework.XposedInstance;
import nep.timeline.cirno.services.RecordingAdapter;
import nep.timeline.cirno.services.RecordingEvidence;
import nep.timeline.cirno.services.RecordingRequestScope;
import nep.timeline.cirno.utils.SystemChecker;

public class RecorderEventHook extends MethodHook {
    public RecorderEventHook(ClassLoader classLoader) {
        super(classLoader, "跟踪录音事件");
    }

    @Override
    protected HookTarget[] getTargets() {
        boolean samsungAndroid17 = SystemChecker.isSamsung(classLoader) && Build.VERSION.SDK_INT >= 37;
        return new HookTarget[] {
                HookTarget.resolve("Recording recorderEvent", loader -> {
                    Class<?> type = Class.forName(samsungAndroid17
                            ? RecordingAdapter.AUDIO_SERVICE : RecordingAdapter.MONITOR, false, loader);
                    var method = type.getDeclaredMethod("recorderEvent", int.class, int.class);
                    if (!RecordingAdapter.signature(method, "recorderEvent")
                            || (!samsungAndroid17 && !XposedInstance.deoptimize(method))) return List.of();
                    return List.of(method);
                }, executable -> callback())
        };
    }

    static CakeHooker.ReplacementCallback callback() {
        return chain -> {
            RecordingRequestScope scope = null;
            try {
                if (RecordingEvidence.running()) scope = new RecordingRequestScope(
                        RecordingEvidence.owner(Binder.getCallingUid(), Binder.getCallingPid()),
                        (int) chain.getArgs().get(0), (int) chain.getArgs().get(1),
                        RecordingEvidence.generation(), RecordingEvidence.clientIdentity(
                                (int) chain.getArgs().get(0)));
            } catch (Throwable error) { Diagnostics.warn("录音请求上下文采集失败", error); }
            try { return chain.proceed(); }
            finally { if (scope != null) scope.close(); }
        };
    }

}
