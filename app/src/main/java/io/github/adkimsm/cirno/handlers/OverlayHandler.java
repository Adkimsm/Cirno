package io.github.adkimsm.cirno.handlers;

import android.os.IBinder;

import java.util.ArrayList;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

import io.github.adkimsm.cirno.entity.AppRecord;
import io.github.adkimsm.cirno.log.Log;
import io.github.adkimsm.cirno.services.AppService;
import io.github.adkimsm.cirno.services.FreezerService;
import io.github.adkimsm.cirno.threads.FreezerHandler;
import io.github.adkimsm.cirno.threads.Handlers;

public class OverlayHandler {
    private static final int PRUNE_THRESHOLD = 64;
    /**
     * AppOps visibility changes can be delivered while addWindow() is still running. Keep the
     * latest value until the add event reaches the overlay handler so a denied window cannot be
     * registered as visible after the visibility callback.
     */
    private static final ConcurrentMap<IBinder, Boolean> APP_WINDOW_VISIBILITY = new ConcurrentHashMap<>();
    private static final ConcurrentMap<IBinder, Boolean> APP_OP_VISIBILITY = new ConcurrentHashMap<>();
    private static final ConcurrentMap<IBinder, IBinder.DeathRecipient> DEATH_RECIPIENTS = new ConcurrentHashMap<>();
    private static final Set<IBinder> PENDING_OR_TRACKED = ConcurrentHashMap.newKeySet();
    private static volatile boolean stopped = false;
    private static volatile boolean handlerUsed = false;

    public static void start() {
        stopped = false;
    }

    public static boolean post(Runnable task) {
        if (stopped || task == null) {
            return false;
        }
        handlerUsed = true;
        return Handlers.postOverlay(task);
    }

    public static void markPending(IBinder token) {
        if (stopped || token == null) {
            return;
        }
        if (PENDING_OR_TRACKED.size() >= PRUNE_THRESHOLD) {
            pruneDeadPendingTokens();
        }
        PENDING_OR_TRACKED.add(token);
    }

    public static boolean hasPendingOrTrackedTokens() {
        return !PENDING_OR_TRACKED.isEmpty();
    }

    public static boolean isTrackedOrPending(IBinder token) {
        return token != null && PENDING_OR_TRACKED.contains(token);
    }

    public static void onWindowAddFailed(IBinder token) {
        if (token == null) {
            return;
        }
        APP_WINDOW_VISIBILITY.remove(token);
        APP_OP_VISIBILITY.remove(token);
        if (!DEATH_RECIPIENTS.containsKey(token)) {
            PENDING_OR_TRACKED.remove(token);
        }
    }

    public static void onWindowAdded(String packageName, int userId, IBinder token) {
        if (stopped || packageName == null || packageName.isEmpty() || token == null) {
            return;
        }

        PENDING_OR_TRACKED.add(token);
        Boolean pendingAppVisible = APP_WINDOW_VISIBILITY.remove(token);
        Boolean pendingAppOpVisible = APP_OP_VISIBILITY.remove(token);
        boolean currentAppVisible = Boolean.TRUE.equals(pendingAppVisible);
        // AppOps visibility is unknown until WindowState initializes it. Do not grant an
        // exemption before that state has been observed.
        boolean appOpVisible = Boolean.TRUE.equals(pendingAppOpVisible);

        AppRecord appRecord = AppService.get(packageName, userId);
        if (appRecord == null) {
            PENDING_OR_TRACKED.remove(token);
            return;
        }

        boolean changed = appRecord.getAppState().addWindowToken(
                token, currentAppVisible, appOpVisible);
        if (changed) {
            FreezerService.thaw(appRecord, "显示悬浮窗");
        }

        // 设置 Binder 死亡监听，并在 onWindowRemoved 时主动 unlinkToDeath 避免泄漏
        IBinder.DeathRecipient recipient = () -> post(
                () -> onWindowRemoved(packageName, userId, token));
        IBinder.DeathRecipient previous = DEATH_RECIPIENTS.put(token, recipient);
        if (previous != null) {
            unlinkQuietly(token, previous);
        }
        try {
            token.linkToDeath(recipient, 0);
        } catch (Exception e) {
            Log.w("OverlayHandler linkToDeath 失败", e);
            DEATH_RECIPIENTS.remove(token, recipient);
            onWindowRemoved(packageName, userId, token);
            return;
        }
        if (stopped && DEATH_RECIPIENTS.remove(token, recipient)) {
            unlinkQuietly(token, recipient);
        }
    }

    public static void onWindowAppVisibilityChanged(String packageName, int userId,
            IBinder token, boolean visible) {
        if (stopped || packageName == null || packageName.isEmpty() || token == null) {
            return;
        }

        if (!DEATH_RECIPIENTS.containsKey(token)) {
            if (APP_WINDOW_VISIBILITY.size() >= PRUNE_THRESHOLD) {
                pruneDeadEntries(APP_WINDOW_VISIBILITY);
            }
            APP_WINDOW_VISIBILITY.put(token, visible);
        }
        AppRecord appRecord = AppService.get(packageName, userId);
        if (appRecord == null) {
            return;
        }

        boolean changed = appRecord.getAppState().setWindowAppVisibility(token, visible);
        onOverlayStateChanged(appRecord, visible, changed);
    }

    public static void onWindowAppOpVisibilityChanged(String packageName, int userId,
            IBinder token, boolean visible) {
        if (stopped || packageName == null || packageName.isEmpty() || token == null) {
            return;
        }

        if (!DEATH_RECIPIENTS.containsKey(token)) {
            if (APP_OP_VISIBILITY.size() >= PRUNE_THRESHOLD) {
                pruneDeadEntries(APP_OP_VISIBILITY);
            }
            APP_OP_VISIBILITY.put(token, visible);
        }
        AppRecord appRecord = AppService.get(packageName, userId);
        if (appRecord == null) {
            return;
        }

        boolean changed = appRecord.getAppState().setWindowAppOpVisibility(token, visible);
        onOverlayStateChanged(appRecord, visible, changed);
    }

    private static void onOverlayStateChanged(AppRecord appRecord, boolean visible,
            boolean changed) {
        if (!changed) {
            return;
        }

        if (visible) {
            FreezerService.thaw(appRecord, "显示悬浮窗");
        } else {
            FreezerHandler.sendFreezeMessageIgnoreMessages(appRecord, "悬浮窗不可见");
        }
    }

    public static void onWindowRemoved(String packageName, int userId, IBinder token) {
        if (token == null) {
            return;
        }

        PENDING_OR_TRACKED.remove(token);
        APP_WINDOW_VISIBILITY.remove(token);
        APP_OP_VISIBILITY.remove(token);
        IBinder.DeathRecipient recipient = DEATH_RECIPIENTS.remove(token);
        if (recipient != null) {
            unlinkQuietly(token, recipient);
        }

        if (packageName == null || packageName.isEmpty()) {
            return;
        }

        AppRecord appRecord = AppService.peek(packageName, userId);
        if (appRecord == null) {
            return;
        }

        if (appRecord.getAppState().removeWindowToken(token)) {
            FreezerHandler.sendFreezeMessageIgnoreMessages(appRecord, "关闭悬浮窗");
        }
    }

    public static void stopForHotReload() {
        stopped = true;
        if (handlerUsed) {
            Handlers.clearOverlayCallbacks();
        }
        for (Map.Entry<IBinder, IBinder.DeathRecipient> entry : new ArrayList<>(DEATH_RECIPIENTS.entrySet())) {
            if (DEATH_RECIPIENTS.remove(entry.getKey(), entry.getValue())) {
                unlinkQuietly(entry.getKey(), entry.getValue());
            }
        }
        APP_WINDOW_VISIBILITY.clear();
        APP_OP_VISIBILITY.clear();
        PENDING_OR_TRACKED.clear();
    }

    private static void pruneDeadPendingTokens() {
        PENDING_OR_TRACKED.removeIf(token -> !DEATH_RECIPIENTS.containsKey(token) && !isBinderAliveSafe(token));
        pruneDeadEntries(APP_WINDOW_VISIBILITY);
        pruneDeadEntries(APP_OP_VISIBILITY);
    }

    private static void pruneDeadEntries(ConcurrentMap<IBinder, Boolean> map) {
        map.keySet().removeIf(token -> !isBinderAliveSafe(token));
    }

    private static boolean isBinderAliveSafe(IBinder token) {
        try {
            return token.isBinderAlive();
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static void unlinkQuietly(IBinder token, IBinder.DeathRecipient recipient) {
        try {
            token.unlinkToDeath(recipient, 0);
        } catch (Throwable ignored) {
        }
    }

    static void resetForTest() {
        stopped = false;
        handlerUsed = false;
        DEATH_RECIPIENTS.clear();
        APP_WINDOW_VISIBILITY.clear();
        APP_OP_VISIBILITY.clear();
        PENDING_OR_TRACKED.clear();
    }

    static int deathRecipientCountForTest() {
        return DEATH_RECIPIENTS.size();
    }

    static int pendingVisibilityCountForTest() {
        return APP_WINDOW_VISIBILITY.size() + APP_OP_VISIBILITY.size();
    }
}
