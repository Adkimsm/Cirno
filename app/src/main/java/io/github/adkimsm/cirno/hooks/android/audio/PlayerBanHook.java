package io.github.adkimsm.cirno.hooks.android.audio;

import android.media.AudioPlaybackConfiguration;

import java.util.List;

import io.github.adkimsm.cirno.reflect.CakeHooker;
import io.github.adkimsm.cirno.entity.AppRecord;
import io.github.adkimsm.cirno.framework.HookTarget;
import io.github.adkimsm.cirno.framework.MethodHook;
import io.github.adkimsm.cirno.handlers.AudioHandler;
import io.github.adkimsm.cirno.log.Log;
import io.github.adkimsm.cirno.services.AppService;
import io.github.adkimsm.cirno.threads.Handlers;
import io.github.adkimsm.cirno.virtuals.AudioPlaybackConfigurationReflect;

public class PlayerBanHook extends MethodHook {
    public PlayerBanHook(ClassLoader classLoader) {
        super(classLoader);
    }

    @Override
    protected HookTarget[] getTargets() {
        return new HookTarget[] {
                HookTarget.method("com.android.server.audio.PlaybackActivityMonitor", "checkBanPlayer", new Object[]{AudioPlaybackConfiguration.class, int.class}, new CakeHooker.Callback() {
            @Override
            public void call(CakeHooker.AfterHookCallback callback) {
                try {
                    boolean result = (boolean) callback.result;

                    Object configuration = callback.getArgs()[0];
                    if (configuration == null) {
                        return;
                    }

                    try {
                        AudioPlaybackConfigurationReflect reflect =
                                new AudioPlaybackConfigurationReflect((AudioPlaybackConfiguration) configuration);

                        int uid = reflect.getClientUid();
                        int interfaceId = reflect.getPlayerInterfaceId();

                        if (result) {
                            Handlers.audio.post(() -> {
                                List<AppRecord> appRecords = AppService.peekByUid(uid);
                                if (appRecords == null || appRecords.isEmpty()) {
                                    return;
                                }

                                for (AppRecord appRecord : appRecords) {
                                    if (appRecord == null)
                                        continue;

                                    AudioHandler.call(appRecord, AudioHandler.PLAYER_STATE_PAUSED, interfaceId);
                                }
                            });
                        }
                    } catch (Exception e) {
                        Log.e("PlayerBanHook 反射失败", e);
                    }

                } catch (Exception e) {
                    Log.e("PlayerBanHook 异常", e);
                }
            }
        })
        };
    }

}
