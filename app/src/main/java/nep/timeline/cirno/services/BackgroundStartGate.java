package nep.timeline.cirno.services;

import nep.timeline.cirno.configs.checkers.AppConfigs;
import nep.timeline.cirno.entity.AppRecord;
import nep.timeline.cirno.virtuals.ProcessRecord;

/** Reads the independent current-freeze and autostart-block inputs for the pure policy. */
public final class BackgroundStartGate {
    private BackgroundStartGate() {
    }

    public static BackgroundStartPolicy.Result evaluate(String packageName, int userId,
            BackgroundStartPolicy.CallerState callerState, boolean authorizedOperation) {
        if (packageName == null || packageName.isEmpty()) {
            return BackgroundStartPolicy.evaluate(callerState, authorizedOperation, null, null);
        }

        Boolean frozen;
        try {
            AppRecord record = AppService.peek(packageName, userId);
            frozen = hasFrozenManagedProcess(record);
        } catch (Throwable ignored) {
            frozen = null;
        }

        Boolean autostartBlocked;
        try {
            autostartBlocked = AppConfigs.isAutostartBlocked(packageName, userId);
        } catch (Throwable ignored) {
            autostartBlocked = null;
        }

        return BackgroundStartPolicy.evaluate(callerState, authorizedOperation, frozen,
                autostartBlocked);
    }

    private static boolean hasFrozenManagedProcess(AppRecord record) {
        if (record == null)
            return false;
        if (record.isFrozen())
            return true;
        for (ProcessRecord process : record.getProcessRecords()) {
            if (process != null && !process.isDeathProcess() && process.isFrozen())
                return true;
        }
        return false;
    }
}
