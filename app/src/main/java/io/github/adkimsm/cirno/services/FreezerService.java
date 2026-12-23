package io.github.adkimsm.cirno.services;

import android.system.Os;
import android.system.OsConstants;

import java.util.List;
import java.util.Objects;

import io.github.adkimsm.cirno.configs.checkers.AppConfigs;
import io.github.adkimsm.cirno.configs.policy.FreezeExemption;
import io.github.adkimsm.cirno.entity.AppRecord;
import io.github.adkimsm.cirno.entity.AppState;
import io.github.adkimsm.cirno.hooks.android.xiaomi.XiaomiHooks;
import io.github.adkimsm.cirno.hooks.android.vivo.VivoHooks;
import io.github.adkimsm.cirno.log.Log;
import io.github.adkimsm.cirno.threads.FreezerHandler;
import io.github.adkimsm.cirno.threads.Handlers;
import io.github.adkimsm.cirno.utils.ForceAppStandbyListener;
import io.github.adkimsm.cirno.utils.FreezeExemptionChecker;
import io.github.adkimsm.cirno.utils.FrozenRW;
import io.github.adkimsm.cirno.virtuals.ProcessRecord;

public class FreezerService {
    // 瞬态豁免（网速活跃）没有可靠的事件源保证之后重新触发冻结，定期重试兜底
    private static final long TRANSIENT_EXEMPTION_RECHECK_MS = 10_000L;

    /**
     * 冻结与解冻改为按 AppRecord 加锁：
     * 不同应用之间的冻结/解冻不再互相串行（旧实现的全局 static synchronized
     * 会让前台切换应用的 thaw 等待其它应用完整的 freezer 流程，造成可感知卡顿）。
     */
    public static void freezer(AppRecord appRecord) {
        if (appRecord != null) freezer(appRecord, appRecord.getAppState());
    }

    public static void freezer(AppRecord appRecord, AppState expectedState) {
        if (appRecord.getAppState() != expectedState)
            return;

        ServiceExecutionEvidence.preflightFreeze(appRecord);

        synchronized (appRecord) {
            // A dequeued retry can outlive the last process while waiting for this lock.
            if (appRecord.getAppState() != expectedState) return;
            long epoch = BackgroundStartRuntime.currentEpoch();
            long remainingProtectionMs = BackgroundStartProtection.remainingMs(appRecord.getPackageName(),
                    appRecord.getUserId(), appRecord, appRecord.getAppState(), epoch);
            if (remainingProtectionMs > 0) {
                FreezerHandler.sendTemporaryFreezeMessage(appRecord, remainingProtectionMs);
                return;
            }

            long serviceRemaining = ServiceExecutionEvidence.remaining(appRecord);
            if (serviceRemaining > 0) {
                appRecord.setServiceFreezeDeferred(true);
                FreezerHandler.sendTemporaryFreezeMessage(appRecord, serviceRemaining);
                return;
            }
            appRecord.setServiceFreezeDeferred(false);

            FreezeExemption exemption = FreezeExemptionChecker.check(appRecord);
            if (exemption != null) {
                if (exemption == FreezeExemption.NETWORK_SPEED) {
                    FreezerHandler.sendTemporaryFreezeMessage(appRecord, TRANSIENT_EXEMPTION_RECHECK_MS);
                } else if (exemption == FreezeExemption.AUDIO) {
                    // Trusted playback is refreshed by player/session events and on-demand
                    // P1.4 deferral; candidate/UNKNOWN states retain their bounded recheck chain.
                } else if (exemption == FreezeExemption.RECORDING) {
                    FreezerHandler.sendTemporaryFreezeMessage(appRecord,
                            RecordingEvidence.remainingMs(appRecord));
                } else if (exemption == FreezeExemption.LOCATION
                        && appRecord.getLocationEvidenceSnapshot().expiresAt() != Long.MAX_VALUE) {
                    FreezerHandler.sendLocationFreezeMessage(appRecord,
                            LocationEvidence.remainingMs(appRecord));
                }
                return;
            }

            // A confirmed stop keeps its original absolute deadline even if an old retry or
            // ordinary freeze message was dequeued before the stop successor was installed.
            boolean audioStillAllowed = AppConfigs.isBackgroundPlayAllowed(
                    appRecord.getPackageName(), appRecord.getUserId())
                    && !AppConfigs.isBlackApp(appRecord.getPackageName(), appRecord.getUserId());
            if (appRecord.getAppState() == expectedState && appRecord.getAppState().hasAudioStop()) {
                if (!audioStillAllowed) {
                    appRecord.getAppState().setAudioStopPending(false);
                } else {
                    long audioDeadline = appRecord.getAppState().getAudioStopDeadline();
                    if (audioDeadline > 0) {
                        long nowUptime = android.os.SystemClock.uptimeMillis();
                        if (AudioPlaybackEvidencePolicy.stopDeadlineReached(audioDeadline, nowUptime)) {
                            appRecord.getAppState().setAudioStopPending(false);
                        } else {
                            FreezerHandler.ensureAudioStopSuccessor(appRecord,
                                    appRecord.getAppState(), audioDeadline);
                            return;
                        }
                    }
                }
            }

            if (AudioPlaybackEvidence.requestFreezeDefer(appRecord, expectedState))
                return;

            boolean hasFrozenProcess = false;
            for (ProcessRecord processRecord : appRecord.getProcessRecords()) {
                if (appRecord.getAppState() != expectedState) return;
                if (processRecord.isDeathProcess())
                    continue;

                // Media controls can publish protection without waiting for this AppRecord lock.
                // Recheck before the next process write. Publication after this check cannot
                // retract that write; recovery follows on the same freezer worker.
                long protectionRemaining = BackgroundStartProtection.remainingMs(
                        appRecord.getPackageName(), appRecord.getUserId(), appRecord,
                        appRecord.getAppState(), epoch);
                if (protectionRemaining > 0) {
                    appRecord.setFrozen(hasFrozenProcess(appRecord));
                    FreezerHandler.sendTemporaryFreezeMessage(appRecord, protectionRemaining);
                    return;
                }

                serviceRemaining = ServiceExecutionEvidence.remaining(appRecord);
                if (serviceRemaining > 0) {
                    appRecord.setFrozen(hasFrozenProcess(appRecord));
                    appRecord.setServiceFreezeDeferred(true);
                    FreezerHandler.sendTemporaryFreezeMessage(appRecord, serviceRemaining);
                    return;
                }

                int behavior = AppConfigs.getProcessBehavior(appRecord.getPackageName(), appRecord.getUserId(), processRecord.getProcessName());
                if (behavior == AppConfigs.PROCESS_BEHAVIOR_KILL) {
                    int pid = processRecord.getPid();
                    try {
                        Os.kill(pid, OsConstants.SIGKILL);
                    } catch (Throwable e) {
                        Log.w("杀死进程失败 pid=" + pid, e);
                    } finally {
                        ProcessService.removeProcessRecordWithoutThawIfCurrent(processRecord, "Cirno process kill");
                    }
                    continue;
                }

                if (processRecord.isFrozen()) {
                    hasFrozenProcess = true;
                    continue;
                }

                if (behavior == AppConfigs.PROCESS_BEHAVIOR_NONE) {
                    continue;
                }

                if (FrozenRW.frozen(processRecord.getRunningUid(), processRecord.getPid())) {
                    processRecord.setFrozen(true);
                    hasFrozenProcess = true;
                }
            }

            if (!hasFrozenProcess) {
                appRecord.setFrozen(false);
                return;
            }

            boolean networkMessageAllowed = AppConfigs.isNetworkMessageAllowed(appRecord.getPackageName(), appRecord.getUserId());

            if (!networkMessageAllowed) {
                Handlers.alarms.post(() -> {
                    try {
                        ForceAppStandbyListener.removeAlarmsForUid(appRecord);
                    } catch (Exception e) {
                        Log.e("移除警报失败", e);
                    }
                });
            }

            appRecord.setFrozen(true);
            AudioPlaybackDiagnostics.count(AudioPlaybackDiagnostics.Counter.ACTUAL_FREEZE);
            NetworkSpeedMonitor.onProcessesChanged(appRecord);

            Handlers.network.post(() -> {
                // 冻结后毫秒级被解冻的场景下，不再销毁已恢复运行应用的 TCP 连接
                if (appRecord.isFrozen())
                    NetworkManagementService.socketDestroy(appRecord);
            });

            if (networkMessageAllowed) {
                if (XiaomiHooks.isAvailable())
                    GreezeManagerServiceWrapper.monitorNet(appRecord.getUid());
                else if (VivoHooks.isAvailable())
                    VivoFreezeNetCtrlWrapper.startTrackerUid(appRecord.getUid());
            }
        }
    }

    public static void thaw(AppRecord appRecord) {
        if (appRecord == null)
            return;

        FreezerHandler.removeAppMessage(appRecord);
        thawProcesses(appRecord);
    }

    static void thawProcesses(AppRecord appRecord) {
        synchronized (appRecord) {
            appRecord.setServiceFreezeDeferred(false);
            if (!appRecord.isFrozen())
                return;
            boolean hadFrozenProcess = hasFrozenProcess(appRecord);

            if (AppConfigs.isNetworkMessageAllowed(appRecord.getPackageName(), appRecord.getUserId())) {
                if (XiaomiHooks.isAvailable())
                    GreezeManagerServiceWrapper.clearMonitorNet(appRecord.getUid());
                else if (VivoHooks.isAvailable())
                    VivoFreezeNetCtrlWrapper.stopTrackerUid(appRecord.getUid());
            }

            for (ProcessRecord processRecord : appRecord.getProcessRecords()) {
                if (processRecord.isDeathProcess() || !processRecord.isFrozen())
                    continue;

                if (FrozenRW.thaw(processRecord.getRunningUid(), processRecord.getPid())) {
                    processRecord.setFrozen(false);
                }
            }

            appRecord.setFrozen(hasFrozenProcess(appRecord));
            if (hadFrozenProcess && !appRecord.isFrozen())
                AudioPlaybackDiagnostics.count(AudioPlaybackDiagnostics.Counter.THAW_ACTUAL);
            NetworkSpeedMonitor.onProcessesChanged(appRecord);
        }
    }

    public static List<AppRecord> getFrozenRecordsSnapshot() {
        List<AppRecord> records = new java.util.ArrayList<>();
        for (AppRecord appRecord : AppService.getAllRecordsSnapshot()) {
            if (appRecord != null && appRecord.isFrozen())
                records.add(appRecord);
        }
        return records;
    }

    public static void thawRecords(List<AppRecord> appRecords) {
        for (AppRecord appRecord : appRecords) {
            if (appRecord != null && appRecord.isFrozen())
                thaw(appRecord);
        }
    }

    public static void freezeRecords(List<AppRecord> appRecords) {
        for (AppRecord appRecord : appRecords) {
            if (appRecord != null && !appRecord.isFrozen())
                freezer(appRecord);
        }
    }

    public static void temporaryUnfreezeIfNeed(int uid, String reason, long interval) {
        List<AppRecord> appRecords = AppService.getByUid(uid);
        if (appRecords.isEmpty())
            return;

        for (AppRecord appRecord : appRecords) {
            if (appRecord == null)
                continue;

            temporaryUnfreezeIfNeed(appRecord, reason, interval);
        }
    }

    public static void temporaryUnfreezeIfNeed(String packageName, int userId, String reason, long interval) {
        temporaryUnfreezeIfNeed(AppService.get(packageName, userId), reason, interval);
    }

    public static void temporaryUnfreezeIfNeed(AppRecord appRecord, String reason, long interval) {
        if (appRecord == null)
            return;

        boolean blacklisted = AppConfigs.isBlackApp(appRecord.getPackageName(), appRecord.getUserId());
        if (!blacklisted && appRecord.isSystem())
            return;

        AppState state = appRecord.getAppState();
        boolean push = Objects.equals(reason, "MESSAGE PUSH");
        if (push && state.isVisible()) return;
        if (appRecord.isFrozen()) {
            if (push) {
                Log.i(appRecord.getPackageNameWithUser() + " " + reason);
            } else {
                Log.d(appRecord.getPackageNameWithUser() + " " + reason);
            }
        }

        if (push) {
            synchronized (state) {
                if (appRecord.getAppState() != state || state.isVisible()) return;
                FreezerHandler.removeAppMessage(appRecord);
                FreezerHandler.waitForNotification(appRecord, state, interval);
            }
            thawProcesses(appRecord);
        } else {
            thaw(appRecord);
            FreezerHandler.sendTemporaryFreezeMessage(appRecord, interval);
        }
    }

    private static boolean hasFrozenProcess(AppRecord appRecord) {
        for (ProcessRecord processRecord : appRecord.getProcessRecords()) {
            if (processRecord != null && !processRecord.isDeathProcess() && processRecord.isFrozen()) {
                return true;
            }
        }
        return false;
    }
}
