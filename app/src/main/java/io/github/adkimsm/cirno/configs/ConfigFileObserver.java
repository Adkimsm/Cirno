package io.github.adkimsm.cirno.configs;

import android.os.FileObserver;
import android.os.Handler;

import java.io.File;
import java.util.List;

import io.github.adkimsm.cirno.GlobalVars;
import io.github.adkimsm.cirno.configs.settings.GlobalSettings;
import io.github.adkimsm.cirno.entity.AppRecord;
import io.github.adkimsm.cirno.handlers.NotificationExemptionHandler;
import io.github.adkimsm.cirno.rekernel.ReKernel;
import io.github.adkimsm.cirno.services.FreezerService;
import io.github.adkimsm.cirno.services.BatteryOptimizationService;
import io.github.adkimsm.cirno.services.AppService;
import io.github.adkimsm.cirno.services.AudioPlaybackEvidence;
import io.github.adkimsm.cirno.services.NetworkSpeedMonitor;
import io.github.adkimsm.cirno.threads.FreezerHandler;
import io.github.adkimsm.cirno.threads.Handlers;
import io.github.adkimsm.cirno.log.Log;
import io.github.adkimsm.cirno.utils.FrozenRW;

public class ConfigFileObserver extends FileObserver {
    private static final String GLOBAL_SETTINGS_FILE = "GlobalSettings.json";
    private static final String APPLICATION_SETTINGS_FILE = "ApplicationSettings.json";
    private static final Object LOCK = new Object();

    public ConfigFileObserver() {
        super(GlobalVars.CONFIG_DIR, FileObserver.DELETE | FileObserver.DELETE_SELF | FileObserver.MODIFY | FileObserver.MOVE_SELF);
        reInit();
        readConfigSynchronized();
    }

    @Override
    public void onEvent(int event, String path) {
        Handler handler = Handlers.config;
        switch (event & FileObserver.ALL_EVENTS) {
            // DELETE_SELF/MOVE_SELF 是对被监视目录自身的事件，path 恒为 null，
            // 不能用 path == null 提前返回（否则目录被删除重建后热更新永久失效）
            case FileObserver.DELETE_SELF:
            case FileObserver.MOVE_SELF: {
                Log.w("配置监听：配置目录被删除/移动 EVENT " + event);
                handler.removeCallbacksAndMessages(null);
                handler.postDelayed(() -> {
                    reInit();
                    // 目录被删除后内核会移除 inotify watch，必须重新注册
                    startWatching();
                    readConfigSynchronized();
                }, 2000);
                break;
            }
            case FileObserver.DELETE:
            case FileObserver.MODIFY: {
                // 只响应两个配置文件的变化，无关文件事件不再取消已排队的重载任务
                if (!GLOBAL_SETTINGS_FILE.equals(path) && !APPLICATION_SETTINGS_FILE.equals(path)) break;
                Log.d("配置热更新：EVENT " + event + " Path " + path);
                handler.removeCallbacksAndMessages(null);
                handler.postDelayed(ConfigFileObserver::readConfigSynchronized, 2000);
                break;
            }
        }
    }

    private static void readConfigSynchronized() {
        synchronized (LOCK) {
            String oldMode = GlobalVars.globalSettings != null ? GlobalVars.globalSettings.freezerMode : null;
            List<AppRecord> frozenRecords = oldMode == null ? List.of() : FreezerService.getFrozenRecordsSnapshot();
            ConfigManager.manager.readConfig();
            String newMode = GlobalVars.globalSettings != null ? GlobalVars.globalSettings.freezerMode : null;
            if (oldMode != null && newMode != null && !oldMode.equals(newMode)) {
                FreezerHandler.handler.post(() -> {
                    if (GlobalVars.globalSettings == null || !newMode.equals(GlobalVars.globalSettings.freezerMode))
                        return;

                    if (GlobalSettings.FREEZER_MODE_FROZEN.equals(newMode)) {
                        FrozenRW.ensureFrozenCgroups();
                    }
                    // 各进程已记录自身被冻结的模式与路径，先按原记录解冻（Frozen 模式会优先迁回原 cgroup），
                    // 再按新模式重冻，不再临时篡改 globalSettings.freezerMode。
                    String switchReason = "切换冻结模式(" + oldMode + "->" + newMode + ")";
                    FreezerService.thawRecords(frozenRecords, switchReason);
                    FreezerService.freezeRecords(frozenRecords, switchReason);
                });
            }
            FreezerHandler.handler.post(() -> FreezerService.thawExemptFrozenRecords("配置变更豁免解冻"));
            BatteryOptimizationService.requestSync(0);
            NetworkSpeedMonitor.onConfigurationChanged();
            ReKernel.syncMonitorNetApps();
            NotificationExemptionHandler.requestRefresh();
            AudioPlaybackEvidence.onConfigurationChanged(AppService.getAllRecordsSnapshot());
            io.github.adkimsm.cirno.services.LocationEvidence.onConfigurationChanged();
            io.github.adkimsm.cirno.services.RecordingEvidence.onConfigurationChanged();
        }
    }

    public void reInit() {
        File configDir = new File(GlobalVars.CONFIG_DIR);
        if (!configDir.exists())
            configDir.mkdir();
        File logDir = new File(GlobalVars.LOG_DIR);
        if (!logDir.exists())
            logDir.mkdir();
    }
}
