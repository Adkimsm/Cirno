package io.github.adkimsm.cirno.services;

import io.github.adkimsm.cirno.configs.checkers.AppConfigs;
import io.github.adkimsm.cirno.entity.AppRecord;
import io.github.adkimsm.cirno.log.Diagnostics;
import io.github.adkimsm.cirno.virtuals.ProcessRecord;

/** Reads the independent current-freeze and autostart-block inputs for the pure policy. */
public final class BackgroundStartGate {
    private BackgroundStartGate() {
    }

    public static BackgroundStartPolicy.Result evaluate(String packageName, int userId, int targetUid,
            BackgroundStartPolicy.CallerState callerState, boolean authorizedOperation) {
        if (packageName == null || packageName.isEmpty() || callerState != BackgroundStartPolicy.CallerState.BACKGROUND
                || authorizedOperation) {
            return BackgroundStartPolicy.evaluate(callerState, authorizedOperation, null, null);
        }

        Boolean frozen;
        try {
            AppRecord record = AppService.peek(packageName, userId);
            frozen = frozenState(record, targetUid);
        } catch (Throwable error) {
            frozen = null;
            Diagnostics.warn("后台启动冻结状态读取失败", packageName + " user=" + userId, error);
        }

        Boolean autostartBlocked;
        try {
            autostartBlocked = AppConfigs.isAutostartBlocked(packageName, userId);
        } catch (Throwable error) {
            autostartBlocked = null;
            Diagnostics.warn("后台启动自启动配置读取失败", packageName + " user=" + userId, error);
        }

        return BackgroundStartPolicy.evaluate(callerState, authorizedOperation, frozen,
                autostartBlocked);
    }

    private static Boolean frozenState(AppRecord record, int targetUid) {
        if (record == null)
            return false;
        if (record.getUid() != targetUid)
            return null;
        for (ProcessRecord process : record.getProcessRecords()) {
            if (process != null && !process.isDeathProcess() && process.isFrozen())
                return true;
        }
        return false;
    }
}
