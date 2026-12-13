package nep.timeline.cirno.threads;

import android.os.Handler;
import android.os.Message;
import android.os.SystemClock;
import nep.timeline.cirno.GlobalVars;
import nep.timeline.cirno.entity.AppRecord;
import nep.timeline.cirno.entity.AppState;
import nep.timeline.cirno.log.Log;

public class FreezerHandler {
    public static final Handler handler = new FreezerMessageHandler(Handlers.makeLooper("Freezer"));

    public static void removeAppMessage(AppRecord appRecord) {
        AppState state = appRecord.getAppState();
        synchronized (state) {
            handler.removeCallbacksAndMessages(appRecord);
            state.setTemporaryFreezeUntil(0);
            state.setAudioStopPending(false);
        }
    }

    public static void sendFreezeMessage(AppRecord appRecord) {
        if (handler.hasMessages(0, appRecord))
            return;

        sendFreezeMessageIgnoreMessages(appRecord);
    }

    public static void sendFreezeMessageIgnoreMessages(AppRecord appRecord) {
        sendFreezeMessageDelayed(appRecord, getFreezeDelayMs(), false);
    }

    public static void sendTemporaryFreezeMessage(AppRecord appRecord, long delayMs) {
        sendFreezeMessageDelayed(appRecord, delayMs, true);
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
        handler.post(() -> {
            if (appRecord.getAppState() == expectedState
                    && nep.timeline.cirno.services.AudioPlaybackEvidence.isCurrentActive(
                            appRecord, expectedState, evidenceRevision))
                nep.timeline.cirno.services.FreezerService.thaw(appRecord);
        });
    }

    /** Use the same token as background freezes so thaw and later protection can cancel this stop. */
    public static boolean postAudioStop(AppRecord appRecord, AppState state, Runnable task, long delayMs) {
        synchronized (state) {
            long now = SystemClock.uptimeMillis();
            if (appRecord.getAppState() != state || state.hasLaterTemporaryFreeze(now, delayMs))
                return false;
            handler.removeCallbacksAndMessages(appRecord);
            state.setTemporaryFreezeUntil(0);
            state.setAudioStopPending(true);
            return handler.postAtTime(task, appRecord, now + delayMs);
        }
    }

    public static void sendAudioFreezeTask(AppRecord appRecord, AppState expectedState,
            long evidenceRevision) {
        if (appRecord == null || expectedState == null)
            return;
        handler.post(() -> {
            if (appRecord.getAppState() == expectedState
                    && !expectedState.hasLaterTemporaryFreeze(SystemClock.uptimeMillis(), 0)
                    && nep.timeline.cirno.services.AudioPlaybackEvidence.isCurrentInactive(
                            appRecord, expectedState, evidenceRevision))
                nep.timeline.cirno.services.FreezerService.freezer(appRecord);
        });
    }

    public static void sendWaitingNotificationFreezeMessage(AppRecord appRecord, long interval) {
        long startTime = System.currentTimeMillis();
        AppState appState = appRecord.getAppState();
        Runnable waitingNotificationRunnable = new Runnable() {
            @Override
            public void run() {
                if (appRecord.getWaitingNotificationRunnable() != this) {
                    return;
                }
                if (!appState.isWaitingNotification()) {
                    clear();
                    return;
                }
                if (System.currentTimeMillis() - startTime > interval) {
                    appState.setWaitingNotification(false);
                    clear();
                    return;
                }
                Handlers.notification.postDelayed(this, 1000);
            }

            private void clear() {
                appRecord.clearWaitingNotificationRunnable();
                Log.d(appRecord.getPackageName() + " 消息处理结束，发送冻结消息");
                FreezerHandler.sendFreezeMessageIgnoreMessages(appRecord);
            }
        };
        appRecord.setWaitingNotificationRunnable(waitingNotificationRunnable);
        Handlers.notification.post(waitingNotificationRunnable);
    }

    private static void sendFreezeMessageDelayed(AppRecord appRecord, long delayMs, boolean temporary) {
        AppState state = appRecord.getAppState();
        synchronized (state) {
            handler.removeCallbacksAndMessages(appRecord);
            state.setAudioStopPending(false);
            long when = SystemClock.uptimeMillis() + Math.max(0L, delayMs);
            Message obtain = handler.obtainMessage(0, appRecord);
            boolean posted = handler.sendMessageAtTime(obtain, when);
            state.setTemporaryFreezeUntil(posted && temporary ? when : 0);
        }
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
