package io.github.adkimsm.cirno.hooks.android.recorder;

import android.os.Binder;
import android.os.Build;

import java.util.List;

import io.github.adkimsm.cirno.reflect.CakeHooker;
import io.github.adkimsm.cirno.log.Diagnostics;
import io.github.adkimsm.cirno.framework.HookTarget;
import io.github.adkimsm.cirno.framework.MethodHook;
import io.github.adkimsm.cirno.framework.XposedInstance;
import io.github.adkimsm.cirno.services.RecordingAdapter;
import io.github.adkimsm.cirno.services.RecordingEvidence;
import io.github.adkimsm.cirno.services.RecordingRequestScope;
import io.github.adkimsm.cirno.utils.SystemChecker;

public class RecorderEventHook extends MethodHook {
    public RecorderEventHook(ClassLoader classLoader) {
        super(classLoader);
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
