package nep.timeline.cirno.hooks.android.recorder;

import android.os.Binder;
import android.os.Build;

import java.util.List;

import nep.timeline.cirno.reflect.CakeHooker;
import nep.timeline.cirno.entity.AppRecord;
import nep.timeline.cirno.framework.HookTarget;
import nep.timeline.cirno.framework.MethodHook;
import nep.timeline.cirno.handlers.RecordingHandler;
import nep.timeline.cirno.services.AppService;
import nep.timeline.cirno.utils.SystemChecker;

public class RecorderEventHook extends MethodHook {
    public RecorderEventHook(ClassLoader classLoader) {
        super(classLoader);
    }

    @Override
    protected HookTarget[] getTargets() {
        boolean samsungAndroid17 = SystemChecker.isSamsung(classLoader) && Build.VERSION.SDK_INT >= 37;
        return new HookTarget[] {
                HookTarget.method(samsungAndroid17 ? "com.android.server.audio.AudioService" : "com.android.server.audio.RecordingActivityMonitor", "recorderEvent", new Object[]{int.class, int.class}, new CakeHooker.Callback() {
            @Override
            public void call(CakeHooker.BeforeHookCallback callback) {
                int uid = Binder.getCallingUid();
                int riid = (int) callback.getArgs()[0];
                int event = (int) callback.getArgs()[1];

                if (riid == RecordingHandler.RECORD_RIID_INVALID)
                    return;

                List<AppRecord> appRecords = AppService.getByUid(uid);

                if (appRecords == null || appRecords.isEmpty())
                    return;

                for (AppRecord appRecord : appRecords) {
                    if (appRecord == null)
                        continue;

                    RecordingHandler.call(appRecord, event, riid);
                }
            }
        })
        };
    }

}
