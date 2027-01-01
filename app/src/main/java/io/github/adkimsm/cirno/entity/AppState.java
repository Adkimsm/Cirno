package io.github.adkimsm.cirno.entity;

import android.os.IBinder;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

public class AppState {
    private Set<IBinder> activities;
    private Set<IBinder> locationListeners;
    private Set<Integer> interfaceIds;
    private Set<Integer> recordingIds;
    private Set<String> cameraIds;
    private Set<IBinder> windowTokens;
    private Set<IBinder> appVisibleWindowTokens;
    private Set<IBinder> appOpVisibleWindowTokens;
    private volatile boolean visible = false;
    private volatile boolean location = false;
    private volatile boolean audio = false;
    private enum AudioStop { NONE, RESTORED, PENDING }
    private AudioStop audioStop = AudioStop.NONE;
    private long audioStopDeadlineUptime;
    private long temporaryFreezeUntil;
    private volatile boolean recording = false;
    private volatile boolean camera = false;
    private volatile boolean overlay = false;
    private volatile boolean vpn = false;
    private volatile boolean networkActive = false;
    private volatile Runnable notificationTimeout;

    public synchronized boolean setVpn(boolean value) {
        if (vpn == value)
            return false;
        vpn = value;
        return true;
    }

    public synchronized boolean setNetworkActive(boolean value) {
        if (networkActive == value)
            return false;
        networkActive = value;
        return true;
    }

    public synchronized Runnable replaceNotificationTimeout(Runnable next) {
        Runnable old = notificationTimeout;
        notificationTimeout = next;
        return old;
    }

    public Runnable getNotificationTimeout() {
        return notificationTimeout;
    }

    public synchronized boolean addActivity(IBinder activity) {
        if (activities == null)
            activities = new HashSet<>(2);
        if (!activities.add(activity) || visible)
            return false;
        visible = true;
        return true;
    }

    public synchronized boolean removeActivity(IBinder activity) {
        if (activities == null || !activities.remove(activity) || !activities.isEmpty())
            return false;
        activities = null;
        if (!visible)
            return false;
        visible = false;
        return true;
    }

    public synchronized void replaceLocationSnapshot(Set<IBinder> listeners, boolean active) {
        if (listeners == null || listeners.isEmpty()) {
            locationListeners = null;
        } else {
            locationListeners = new HashSet<>(listeners);
        }
        location = active;
    }

    public synchronized boolean replaceAudioSnapshot(Set<Integer> activeInterfaceIds,
            boolean active) {
        boolean changed;
        if (activeInterfaceIds == null || activeInterfaceIds.isEmpty()) {
            boolean idsChanged = interfaceIds != null && !interfaceIds.isEmpty();
            changed = idsChanged || audio != active;
            interfaceIds = null;
        } else {
            Set<Integer> activeIds = new HashSet<>(activeInterfaceIds);
            changed = !activeIds.equals(interfaceIds) || audio != active;
            interfaceIds = activeIds;
        }
        audio = active;
        if (active) {
            audioStop = AudioStop.NONE;
            audioStopDeadlineUptime = 0;
        }
        return changed;
    }

    public synchronized boolean hasRestoredAudioStop() {
        return audioStop == AudioStop.RESTORED;
    }

    public synchronized boolean hasAudioStop() {
        return audioStop != AudioStop.NONE;
    }

    public synchronized void setAudioStopPending(boolean pending) {
        audioStop = pending ? AudioStop.PENDING : AudioStop.NONE;
        if (!pending)
            audioStopDeadlineUptime = 0;
    }

    public synchronized long getAudioStopDeadline() {
        return audioStopDeadlineUptime;
    }

    public synchronized void setAudioStopDeadline(long uptime) {
        audioStopDeadlineUptime = Math.max(0L, uptime);
    }

    public synchronized boolean hasAudioStopDeadline() {
        return audioStop != AudioStop.NONE && audioStopDeadlineUptime > 0;
    }

    public synchronized void setTemporaryFreezeUntil(long uptime) {
        temporaryFreezeUntil = uptime;
    }

    public synchronized boolean hasLaterTemporaryFreeze(long uptime, long delayMs) {
        return temporaryFreezeUntil - uptime > delayMs;
    }

    public synchronized void replaceRecordingSnapshot(Set<Integer> ids, boolean active) {
        if (ids == null || ids.isEmpty()) {
            recordingIds = null;
        } else {
            recordingIds = new HashSet<>(ids);
        }
        recording = active;
    }

    public synchronized boolean addCameraId(String cameraId) {
        if (cameraId == null)
            return false;
        if (cameraIds == null)
            cameraIds = new HashSet<>(2);
        if (!cameraIds.add(cameraId) || camera)
            return false;
        camera = true;
        return true;
    }

    public synchronized boolean removeCameraId(String cameraId) {
        if (cameraId == null || cameraIds == null || !cameraIds.remove(cameraId) || !cameraIds.isEmpty())
            return false;
        cameraIds = null;
        if (!camera)
            return false;
        camera = false;
        return true;
    }

    public synchronized boolean clearCameraIds() {
        if ((cameraIds == null || cameraIds.isEmpty()) && !camera)
            return false;
        cameraIds = null;
        camera = false;
        return true;
    }

    public synchronized boolean addWindowToken(IBinder token, boolean appVisible,
            boolean appOpVisible) {
        if (token == null)
            return false;
        if (windowTokens == null)
            windowTokens = new HashSet<>(2);
        if (!windowTokens.add(token))
            return false;
        if (appVisible) {
            if (appVisibleWindowTokens == null)
                appVisibleWindowTokens = new HashSet<>(2);
            appVisibleWindowTokens.add(token);
        }
        if (appOpVisible) {
            if (appOpVisibleWindowTokens == null)
                appOpVisibleWindowTokens = new HashSet<>(2);
            appOpVisibleWindowTokens.add(token);
        }
        boolean wasOverlay = overlay;
        updateOverlayState();
        return !wasOverlay && overlay;
    }

    public synchronized boolean setWindowAppVisibility(IBinder token, boolean visible) {
        if (token == null || windowTokens == null || !windowTokens.contains(token))
            return false;
        boolean changed;
        if (visible) {
            if (appVisibleWindowTokens == null)
                appVisibleWindowTokens = new HashSet<>(2);
            changed = appVisibleWindowTokens.add(token);
        } else {
            changed = appVisibleWindowTokens != null && appVisibleWindowTokens.remove(token);
            if (changed && appVisibleWindowTokens.isEmpty())
                appVisibleWindowTokens = null;
        }
        if (!changed)
            return false;
        boolean wasOverlay = overlay;
        updateOverlayState();
        return wasOverlay != overlay;
    }

    public synchronized boolean setWindowAppOpVisibility(IBinder token, boolean visible) {
        if (token == null || windowTokens == null || !windowTokens.contains(token))
            return false;
        boolean changed;
        if (visible) {
            if (appOpVisibleWindowTokens == null)
                appOpVisibleWindowTokens = new HashSet<>(2);
            changed = appOpVisibleWindowTokens.add(token);
        } else {
            changed = appOpVisibleWindowTokens != null && appOpVisibleWindowTokens.remove(token);
            if (changed && appOpVisibleWindowTokens.isEmpty())
                appOpVisibleWindowTokens = null;
        }
        if (!changed)
            return false;
        boolean wasOverlay = overlay;
        updateOverlayState();
        return wasOverlay != overlay;
    }

    public synchronized boolean removeWindowToken(IBinder token) {
        if (token == null || windowTokens == null || !windowTokens.remove(token))
            return false;
        if (windowTokens.isEmpty())
            windowTokens = null;
        if (appVisibleWindowTokens != null && appVisibleWindowTokens.remove(token) && appVisibleWindowTokens.isEmpty())
            appVisibleWindowTokens = null;
        if (appOpVisibleWindowTokens != null && appOpVisibleWindowTokens.remove(token) && appOpVisibleWindowTokens.isEmpty())
            appOpVisibleWindowTokens = null;
        boolean wasOverlay = overlay;
        updateOverlayState();
        return wasOverlay && !overlay;
    }

    private void updateOverlayState() {
        if (appVisibleWindowTokens == null || appOpVisibleWindowTokens == null) {
            overlay = false;
            return;
        }
        for (IBinder token : appVisibleWindowTokens) {
            if (appOpVisibleWindowTokens.contains(token)) {
                overlay = true;
                return;
            }
        }
        overlay = false;
    }

    public boolean isVisible() {
        return visible;
    }

    public boolean isLocation() {
        return location;
    }

    public boolean isAudio() {
        return audio;
    }

    public boolean isRecording() {
        return recording;
    }

    public boolean isCamera() {
        return camera;
    }

    public boolean isOverlay() {
        return overlay;
    }

    public boolean isVpn() {
        return vpn;
    }

    public boolean isNetworkActive() {
        return networkActive;
    }

    public boolean isWaitingNotification() {
        return notificationTimeout != null;
    }



    public synchronized Map<String, Object> saveState() {
        HashMap<String, Object> state = new HashMap<>();
        state.put("activities", copySet(activities));
        state.put("cameraIds", copySet(cameraIds));
        state.put("windowTokens", copySet(windowTokens));
        state.put("appVisibleWindowTokens", copySet(appVisibleWindowTokens));
        state.put("appOpVisibleWindowTokens", copySet(appOpVisibleWindowTokens));
        state.put("visible", visible);
        if (audioStop != AudioStop.NONE) {
            state.put("pendingAudioStop", true);
            state.put("audioStopDeadline", audioStopDeadlineUptime);
        }
        state.put("camera", camera);
        state.put("overlay", overlay);
        state.put("vpn", vpn);
        state.put("networkActive", networkActive);
        return state;
    }

    private static <T> List<T> copySet(Set<T> set) {
        return set == null || set.isEmpty() ? List.of() : new ArrayList<>(set);
    }

    public synchronized void restoreState(Object savedState) {
        if (!(savedState instanceof Map<?, ?> state))
            return;

        activities = null;
        locationListeners = null;
        interfaceIds = null;
        recordingIds = null;
        cameraIds = null;
        windowTokens = null;
        appVisibleWindowTokens = null;
        appOpVisibleWindowTokens = null;

        for (Object value : getList(state, "activities")) {
            if (value instanceof IBinder) {
                if (activities == null)
                    activities = new HashSet<>(2);
                activities.add((IBinder) value);
            }
        }
        for (Object value : getList(state, "cameraIds")) {
            if (value instanceof String) {
                if (cameraIds == null)
                    cameraIds = new HashSet<>(2);
                cameraIds.add((String) value);
            }
        }
        // Window visibility is owned by WindowManagerService and must be re-established by fresh
        // addWindow()/setViewVisibility()/AppOps callbacks after a hot reload. Restoring old
        // tokens or visibility flags could grant an exemption before a window is visible.
        visible = getBoolean(state, "visible") || (activities != null && !activities.isEmpty());
        // Rebuild from live provider registrations, including death recipients, after reload.
        location = false;
        // Audio exemptions are rebuilt from live platform snapshots after reload.
        audio = false;
        audioStop = getBoolean(state, "pendingAudioStop") ? AudioStop.RESTORED : AudioStop.NONE;
        Object savedDeadline = state.get("audioStopDeadline");
        audioStopDeadlineUptime = audioStop != AudioStop.NONE && savedDeadline instanceof Number
                ? Math.max(0L, ((Number) savedDeadline).longValue()) : 0;
        // Rebuild from live recording states; old IDs/booleans are not trusted across reload.
        recording = false;
        camera = getBoolean(state, "camera") || (cameraIds != null && !cameraIds.isEmpty());
        // Older versions only saved effective visibility. Do not infer either independent input
        // from that value; new visibility callbacks will reconcile restored windows.
        updateOverlayState();
        vpn = getBoolean(state, "vpn");
        networkActive = getBoolean(state, "networkActive");
        // A wait belongs to its original process lifetime and handler queue.
        notificationTimeout = null;
    }

    private static List<?> getList(Map<?, ?> state, String key) {
        Object value = state.get(key);
        return value instanceof List<?> ? (List<?>) value : List.of();
    }

    private static boolean getBoolean(Map<?, ?> state, String key) {
        Object value = state.get(key);
        return value instanceof Boolean && (Boolean) value;
    }
}
