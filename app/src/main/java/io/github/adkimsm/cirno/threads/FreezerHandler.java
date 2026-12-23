package io.github.adkimsm.cirno.threads;

import android.os.Handler;
import android.os.Message;
import android.os.SystemClock;
import io.github.adkimsm.cirno.GlobalVars;
import io.github.adkimsm.cirno.entity.AppRecord;
import io.github.adkimsm.cirno.entity.AppState;
import io.github.adkimsm.cirno.log.Log;
import io.github.adkimsm.cirno.services.FreezerService;

public class FreezerHandler {
    private static final int FREEZE = 0; // Also matches audio stop callbacks with the app token.
    static final int LOCATION_FREEZE = 1;
    public static final Handler handler = new Handler(Handlers.makeLooper("Freezer"));

    public static void removeAppMessage(AppRecord appRecord) {
        AppState state = appRecord.getAppState();
        synchronized (state) {
            if (appRecord.getAppState() != state) return;
            handler.removeCallbacksAndMessages(appRecord);
            state.setTemporaryFreezeUntil(0);
            // Removing queued messages does not erase an outstanding audio-stop obligation;
            // only new trusted playback, instance reset or the reached deadline may do that.
        }
    }

    public static void sendFreezeMessage(AppRecord appRecord) {
        sendFreezeMessageIfAbsent(appRecord, getFreezeDelayMs(), false);
    }

    public static void sendTemporaryFreezeMessageIfAbsent(AppRecord appRecord, long delayMs) {
        sendFreezeMessageIfAbsent(appRecord, delayMs, true);
    }

    private static void sendFreezeMessageIfAbsent(AppRecord appRecord, long delayMs, boolean temporary) {
        AppState state = appRecord.getAppState();
        synchronized (state) {
            if (handler.hasMessages(FREEZE, appRecord) || handler.hasMessages(LOCATION_FREEZE, appRecord))
                return;
            long when = SystemClock.uptimeMillis() + Math.max(0L, delayMs);
            postFreezeLocked(appRecord, state, FREEZE, when, temporary);
        }
    }

    public static void sendFreezeMessageIgnoreMessages(AppRecord appRecord) {
        sendFreezeMessageDelayed(appRecord, getFreezeDelayMs(), false, FREEZE);
    }

    public static void sendTemporaryFreezeMessage(AppRecord appRecord, long delayMs) {
        sendFreezeMessageDelayed(appRecord, delayMs, true, FREEZE);
    }

    public static void sendLocationFreezeMessage(AppRecord appRecord, long delayMs) {
        sendFreezeMessageDelayed(appRecord, delayMs, true, LOCATION_FREEZE);
    }

    /** A removed registration or revoked exemption can shorten only its own pending retry. */
    public static void sendLocationEndedFreezeMessage(AppRecord appRecord) {
        AppState state = appRecord.getAppState();
        synchronized (state) {
            if (handler.hasMessages(FREEZE, appRecord)) return;
            long now = SystemClock.uptimeMillis();
            long delay = Math.max(0L, getFreezeDelayMs());
            if (handler.hasMessages(LOCATION_FREEZE, appRecord) && !state.hasLaterTemporaryFreeze(now, delay))
                return;
            postFreezeLocked(appRecord, state, FREEZE, now + delay, false);
        }
    }

    /** Keep the original background delay unless a freeze attempt already waited for a service. */
    public static void sendServiceExecutionEndedFreezeMessage(AppRecord appRecord) {
        if (appRecord.isServiceFreezeDeferred()) {
            appRecord.setServiceFreezeDeferred(false);
            sendTemporaryFreezeMessage(appRecord, 0);
        } else {
            sendFreezeMessage(appRecord);
        }
    }

    public static void sendAudioThawTask(AppRecord appRecord, AppState expectedState,
            long evidenceRevision) {
        if (appRecord == null || expectedState == null)
            return;
        boolean posted = handler.post(() -> {
            if (appRecord.getAppState() == expectedState
                    && io.github.adkimsm.cirno.services.AudioPlaybackEvidence.isCurrentActive(
                            appRecord, expectedState, evidenceRevision)) {
                long generation = io.github.adkimsm.cirno.services.AudioPlaybackEvidence
                        .currentPlaybackGeneration(appRecord, expectedState, evidenceRevision);
                if (generation < 0)
                    return;
                boolean pendingFreeze = handler.hasMessages(FREEZE, appRecord)
                        || handler.hasMessages(LOCATION_FREEZE, appRecord);
                boolean needsRestore = appRecord.isFrozen() || hasFrozenProcess(appRecord)
                        || pendingFreeze || expectedState.hasAudioStop();
                if (!needsRestore
                        && io.github.adkimsm.cirno.services.AudioPlaybackEvidence.isThawCompleted(
                                appRecord, expectedState, evidenceRevision, generation))
                    return;
                io.github.adkimsm.cirno.services.AudioPlaybackDiagnostics.count(
                        io.github.adkimsm.cirno.services.AudioPlaybackDiagnostics.Counter.THAW_EXECUTED);
                try {
                    FreezerService.thaw(appRecord);
                    io.github.adkimsm.cirno.services.AudioPlaybackEvidence.markThawCompleted(
                            appRecord, expectedState, evidenceRevision, generation);
                } catch (Throwable error) {
                    Log.e("音频解冻", error);
                }
            }
        });
        if (posted) {
            io.github.adkimsm.cirno.services.AudioPlaybackDiagnostics.count(
                    io.github.adkimsm.cirno.services.AudioPlaybackDiagnostics.Counter.THAW_POSTED);
        } else {
            io.github.adkimsm.cirno.services.AudioPlaybackDiagnostics.count(
                    io.github.adkimsm.cirno.services.AudioPlaybackDiagnostics.Counter.POST_REJECTED);
            Log.w("音频解冻任务投递失败");
        }
    }

    private static boolean hasFrozenProcess(AppRecord appRecord) {
        for (io.github.adkimsm.cirno.virtuals.ProcessRecord processRecord
                : appRecord.getProcessRecords()) {
            if (processRecord != null && !processRecord.isDeathProcess()
                    && processRecord.isFrozen())
                return true;
        }
        return false;
    }

    /** Use the same token as background freezes so thaw and later protection can cancel this stop. */
    public static boolean postAudioStop(AppRecord appRecord, AppState state, Runnable task, long delayMs) {
        synchronized (state) {
            long now = SystemClock.uptimeMillis();
            long deadline = state.getAudioStopDeadline();
            long effectiveDelay = deadline > 0 ? Math.max(0L, deadline - now) : delayMs;
            if (deadline <= 0) {
                deadline = now + Math.max(0L, delayMs);
                state.setAudioStopDeadline(deadline);
            }
            if (appRecord.getAppState() != state
                    || state.hasLaterTemporaryFreeze(now, effectiveDelay))
                return false;
            handler.removeCallbacksAndMessages(appRecord);
            state.setTemporaryFreezeUntil(0);
            state.setAudioStopPending(true);
            boolean posted = handler.postAtTime(task, appRecord, now + Math.max(0L, effectiveDelay));
            if (!posted) {
                io.github.adkimsm.cirno.services.AudioPlaybackDiagnostics.count(
                        io.github.adkimsm.cirno.services.AudioPlaybackDiagnostics.Counter.POST_REJECTED);
                // Keep the obligation visible; retry once on the same worker if it is still alive.
                boolean retried = handler.post(() -> task.run());
                if (!retried)
                    Log.w("音频停播任务投递失败");
            }
            return posted;
        }
    }

    /**
     * Re-installs a missing stop successor at the original deadline without extending or
     * shortening the configured user delay.
     */
    public static boolean ensureAudioStopSuccessor(AppRecord appRecord, AppState state,
            long deadlineUptime) {
        synchronized (state) {
            if (appRecord.getAppState() != state || !state.hasAudioStop()
                    || deadlineUptime <= 0)
                return false;
            long now = SystemClock.uptimeMillis();
            if (deadlineUptime <= now)
                return false;
            if (handler.hasMessages(FREEZE, appRecord)
                    || handler.hasMessages(LOCATION_FREEZE, appRecord))
                return true;
            Message message = Message.obtain(handler, () -> {
                try {
                    FreezerService.freezer(appRecord, state);
                } catch (Throwable error) {
                    Log.e("Freezer", error);
                }
            });
            message.what = FREEZE;
            message.obj = appRecord;
            boolean posted = handler.sendMessageAtTime(message, deadlineUptime);
            if (!posted)
                Log.w("音频停播后继投递失败");
            return posted;
        }
    }

    public static void sendAudioFreezeTask(AppRecord appRecord, AppState expectedState,
            long evidenceRevision) {
        if (appRecord == null || expectedState == null)
            return;
        boolean posted = handler.post(() -> {
            if (appRecord.getAppState() != expectedState
                    || expectedState.hasLaterTemporaryFreeze(SystemClock.uptimeMillis(), 0))
                return;
            if (io.github.adkimsm.cirno.services.AudioPlaybackEvidence.isCurrentInactive(
                    appRecord, expectedState, evidenceRevision)) {
                FreezerService.freezer(appRecord, expectedState);
            } else if (io.github.adkimsm.cirno.services.AudioPlaybackEvidence.isCurrentInactiveStale(
                    appRecord, expectedState, evidenceRevision)) {
                // The final inactive state is still current for this exact instance; only the
                // 750ms freshness gate rejected a late queue. Re-evaluate all protections once.
                FreezerService.freezer(appRecord, expectedState);
            }
        });
        if (!posted) {
            io.github.adkimsm.cirno.services.AudioPlaybackDiagnostics.count(
                    io.github.adkimsm.cirno.services.AudioPlaybackDiagnostics.Counter.POST_REJECTED);
            Log.w("音频冻结任务投递失败");
        }
    }

    public static void waitForNotification(AppRecord record, AppState state, long interval) {
        synchronized (state) {
            if (record.getAppState() != state || state.isVisible()) return;
            Runnable timeout = new Runnable() {
                @Override public void run() { finishNotificationWait(record, state, this); }
            };
            Runnable old = state.replaceNotificationTimeout(timeout);
            if (old != null) Handlers.notification.removeCallbacks(old);
            if (!Handlers.notification.postDelayed(timeout, Math.max(0L, interval))) timeout.run();
        }
    }

    public static void cancelNotificationWait(AppState state) {
        Runnable old = state.replaceNotificationTimeout(null);
        if (old != null) Handlers.notification.removeCallbacks(old);
    }

    public static void notificationReceived(AppRecord record) {
        AppState state = record.getAppState();
        Runnable timeout = state.getNotificationTimeout();
        if (timeout != null) finishNotificationWait(record, state, timeout);
    }

    private static void finishNotificationWait(AppRecord record, AppState state, Runnable timeout) {
        synchronized (state) {
            if (record.getAppState() != state || state.getNotificationTimeout() != timeout) return;
            cancelNotificationWait(state);
            if (!state.isVisible() && !state.hasLaterTemporaryFreeze(SystemClock.uptimeMillis(), getFreezeDelayMs()))
                sendFreezeMessageIgnoreMessages(record);
        }
    }

    private static void sendFreezeMessageDelayed(AppRecord appRecord, long delayMs, boolean temporary, int what) {
        AppState state = appRecord.getAppState();
        synchronized (state) {
            if (appRecord.getAppState() != state) return;
            long now = SystemClock.uptimeMillis();
            if (what == LOCATION_FREEZE) {
                // A temporary wakeup already has a retry that will recheck location on expiry.
                if (!appRecord.isServiceFreezeDeferred() && state.hasLaterTemporaryFreeze(now, 0)
                        && handler.hasMessages(FREEZE, appRecord)) return;
                if (delayMs == Long.MAX_VALUE) {
                    removeAppMessage(appRecord);
                    return;
                }
            }
            postFreezeLocked(appRecord, state, what, now + Math.max(0L, delayMs), temporary);
        }
    }

    private static void postFreezeLocked(AppRecord appRecord, AppState state, int what, long when, boolean temporary) {
        if (appRecord.getAppState() != state) return;
        handler.removeCallbacksAndMessages(appRecord);
        Message message = Message.obtain(handler, () -> {
            try {
                FreezerService.freezer(appRecord, state);
            } catch (Throwable error) {
                Log.e("Freezer", error);
            }
        });
        message.what = what;
        message.obj = appRecord;
        boolean posted = handler.sendMessageAtTime(message, when);
        state.setTemporaryFreezeUntil(posted && temporary ? when : 0);
        if (!posted)
            io.github.adkimsm.cirno.services.AudioPlaybackDiagnostics.count(
                    io.github.adkimsm.cirno.services.AudioPlaybackDiagnostics.Counter.POST_REJECTED);
    }

    /**
     * 每次实时读取冻结延时：
     * 旧实现缓存在 static final 字段，类加载早于配置载入时会永远为 0（失去防抖），
     * 且配置热更新永不生效。
     */
    public static long getFreezeDelayMs() {
        if (GlobalVars.globalSettings == null) {
            return 5_000L;
        }
        return 1000L * GlobalVars.globalSettings.freezeDelay;
    }
}
