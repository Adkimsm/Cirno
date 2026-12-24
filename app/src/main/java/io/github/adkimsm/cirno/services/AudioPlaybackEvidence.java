package io.github.adkimsm.cirno.services;

import android.content.ComponentName;
import android.content.Context;
import android.media.AudioManager;
import android.media.AudioPlaybackConfiguration;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.os.SystemClock;
import android.os.UserHandle;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.Executor;
import java.util.function.BooleanSupplier;

import io.github.adkimsm.cirno.configs.checkers.AppConfigs;
import io.github.adkimsm.cirno.entity.AudioEvidenceSnapshot;
import io.github.adkimsm.cirno.entity.AppRecord;
import io.github.adkimsm.cirno.entity.AppState;
import io.github.adkimsm.cirno.handlers.AudioHandler;
import io.github.adkimsm.cirno.log.Diagnostics;
import io.github.adkimsm.cirno.log.Log;
import io.github.adkimsm.cirno.reflect.CakeReflection;
import io.github.adkimsm.cirno.threads.FreezerHandler;
import io.github.adkimsm.cirno.threads.Handlers;
import io.github.adkimsm.cirno.virtuals.AudioPlaybackConfigurationReflect;

/** Bounded, asynchronous reconciliation of player events against the system audio snapshot. */
public final class AudioPlaybackEvidence {
    static final int MAX_TRACKED_RECORDS = 256;
    private static final long SNAPSHOT_FRESH_MS = AudioPlaybackEvidencePolicy.SNAPSHOT_FRESH_MS;
    private static final long START_GRACE_MS = AudioPlaybackEvidencePolicy.START_GRACE_MS;
    private static final long RECHECK_MS = AudioPlaybackEvidencePolicy.RECHECK_MS;
    private static final long QUERY_MAX_MS = AudioPlaybackEvidencePolicy.QUERY_MAX_MS;
    private static final long DEFER_BUDGET_MS = AudioPlaybackEvidencePolicy.DEFER_BUDGET_MS;

    private static final Object LOCK = new Object();
    private static final IdentityHashMap<AppRecord, Evidence> EVIDENCE = new IdentityHashMap<>();
    private static final IdentityHashMap<AppRecord, Boolean> PENDING = new IdentityHashMap<>();
    private static boolean queryPosted;
    private static boolean queryInFlight;
    private static long querySerial;
    private static Runnable queryTimeoutRunnable;
    private static boolean active;
    private static final Set<Integer> routeCapabilityObservedUids = new HashSet<>();
    private static long revision;
    private static long restoreSerial;
    private static long lifecycleGeneration = -1;
    private static long nextCapacityWarning;
    private static long nextTimeoutWarning;

    private static final Object EVENT_LOCK = new Object();
    private static final AudioSessionSubscriptions SESSION_SUBSCRIPTIONS =
            new AudioSessionSubscriptions();
    private static final Map<Integer, UserSessionListener> USER_SESSION_LISTENERS =
            new HashMap<>();
    private static final Map<AudioSessionSubscriptions.Key, Integer> SESSION_STATES =
            new HashMap<>();
    private static final Map<Integer, String> LAST_PLAYBACK_SIGNATURES = new HashMap<>();
    private static AudioManager playbackCallbackManager;
    private static AudioManager.AudioPlaybackCallback playbackCallback;
    private static long playbackCallbackGeneration;
    private static boolean listenersRegistered;
    private static volatile boolean sourceCoverageProven;

    private AudioPlaybackEvidence() {
    }

    public static void start() {
        synchronized (LOCK) {
            active = true;
            // reset() advances the subscription generation at teardown, not at startup.
            lifecycleGeneration = SESSION_SUBSCRIPTIONS.generation();
            routeCapabilityObservedUids.clear();
            EVIDENCE.clear();
            PENDING.clear();
            restoreSerial++;
            nextCapacityWarning = 0;
            nextTimeoutWarning = 0;
            queryPosted = false;
            queryInFlight = false;
            querySerial++;
            revision++;
        }
        sourceCoverageProven = false;
        AudioPlaybackDiagnostics.reset();
    }

    public static void stopForHotReload() {
        sourceCoverageProven = false;
        synchronized (LOCK) {
            active = false;
            lifecycleGeneration = -1;
            EVIDENCE.clear();
            PENDING.clear();
            restoreSerial++;
            routeCapabilityObservedUids.clear();
            queryPosted = false;
            queryInFlight = false;
            querySerial++;
            if (queryTimeoutRunnable != null) {
                Handlers.audio.removeCallbacks(queryTimeoutRunnable);
                queryTimeoutRunnable = null;
            }
            revision++;
        }
        unregisterEventListeners();
        AudioPlaybackDiagnostics.flush("reload");
    }

    static long lifecycleGeneration() {
        synchronized (LOCK) {
            return lifecycleGeneration;
        }
    }

    public static void forget(AppRecord record) {
        if (record == null)
            return;
        boolean lastForUid = AppService.peekByUid(record.getUid()).size() <= 1;
        synchronized (LOCK) {
            EVIDENCE.remove(record);
            PENDING.remove(record);
            if (lastForUid)
                routeCapabilityObservedUids.remove(record.getUid());
            record.setAudioEvidenceSnapshot(AudioEvidenceSnapshot.inactive());
        }
        schedulePackageSessionCleanup(record.getUserId(), record.getPackageName());
    }

    /** Unbind package-scoped controller callbacks outside all record/audio locks. */
    private static void schedulePackageSessionCleanup(int userId, String packageName) {
        if (packageName == null)
            return;
        long generation = lifecycleGeneration();
        try {
            Handlers.audio.post(() -> {
                if (generation != lifecycleGeneration())
                    return;
                AppRecord current = AppService.peek(packageName, userId);
                if (current != null && !current.getProcessRecords().isEmpty() && audioAllowed(current))
                    return; // Already restarted or re-enabled before cleanup ran.
                List<AudioSessionSubscriptions.Registration> removed =
                        SESSION_SUBSCRIPTIONS.removePackage(userId, packageName);
                if (removed.isEmpty())
                    return;
                synchronized (EVENT_LOCK) {
                    UserSessionListener listener = USER_SESSION_LISTENERS.get(userId);
                    if (listener != null)
                        listener.unboundPackages.add(packageName);
                    for (AudioSessionSubscriptions.Registration registration : removed)
                        SESSION_STATES.remove(registration.key);
                }
                for (AudioSessionSubscriptions.Registration registration : removed)
                    unbindRegistration(registration);
            });
        } catch (Throwable error) {
            Diagnostics.warn("音频会话清理投递失败", error);
        }
    }

    private static boolean audioAllowed(AppRecord record) {
        return AppConfigs.isBackgroundPlayAllowed(record.getPackageName(), record.getUserId())
                && !AppConfigs.isBlackApp(record.getPackageName(), record.getUserId());
    }

    public static boolean isCurrentActive(AppRecord record,
            AppState expectedState, long expectedRevision) {
        if (!audioAllowed(record))
            return false;
        AudioEvidenceSnapshot snapshot = record.getAudioEvidenceSnapshot();
        return snapshot != null && snapshot.active() && !snapshot.snapshotUnknown()
                && !snapshot.unknownExpired()
                && snapshot.revision() == expectedRevision
                && AudioPlaybackEvidencePolicy.snapshotFresh(snapshot.snapshotAt(),
                        SystemClock.elapsedRealtime(), SNAPSHOT_FRESH_MS)
                && snapshot.appState() == expectedState && record.getAppState() == expectedState;
    }

    public static boolean isCurrentInactive(AppRecord record,
            AppState expectedState, long expectedRevision) {
        AudioEvidenceSnapshot snapshot = record.getAudioEvidenceSnapshot();
        return snapshot != null && !snapshot.active() && !snapshot.hasEvidence()
                && snapshot.revision() == expectedRevision
                && (snapshot.unknownExpired() || !snapshot.snapshotUnknown())
                && AudioPlaybackEvidencePolicy.snapshotFresh(snapshot.snapshotAt(),
                        SystemClock.elapsedRealtime(), SNAPSHOT_FRESH_MS)
                && snapshot.appState() == expectedState && record.getAppState() == expectedState;
    }

    /**
     * Late audio freeze tasks may only fail the 750ms freshness gate after the final inactive
     * state was published for this exact instance/revision. Such a task gets one current-state
     * re-evaluation; a newer playback changes the revision and is never frozen by the old task.
     */
    public static boolean isCurrentInactiveStale(AppRecord record,
            AppState expectedState, long expectedRevision) {
        AudioEvidenceSnapshot snapshot = record.getAudioEvidenceSnapshot();
        return snapshot != null && !snapshot.active() && !snapshot.hasEvidence()
                && snapshot.revision() == expectedRevision
                && (snapshot.unknownExpired() || !snapshot.snapshotUnknown())
                && snapshot.snapshotAt() != 0
                && snapshot.appState() == expectedState && record.getAppState() == expectedState;
    }

    private static void publishSnapshot(AppRecord record, Evidence evidence) {
        record.setAudioEvidenceSnapshot(evidence.snapshot());
    }

    public static void refreshAll(List<AppRecord> records) {
        if (records == null || records.isEmpty())
            return;
        long serial;
        synchronized (LOCK) {
            if (!active)
                return;
            serial = ++restoreSerial;
        }
        AudioPlaybackDiagnostics.count(AudioPlaybackDiagnostics.Counter.ENQUEUE_RESTORE);
        if (!Handlers.audio.post(() -> registerAndDiscover(records, serial)))
            Log.w("音频播放恢复查询投递失败");
    }

    /** Register event sources before the one calibration read. */
    private static void registerAndDiscover(List<AppRecord> records, long serial) {
        synchronized (LOCK) {
            if (!active || serial != restoreSerial)
                return;
        }
        ensureEventListeners(AppService.getAllRecordsSnapshot());
        // Calibration runs after listener registration, then the blocking read goes to audioQuery.
        if (!Handlers.audioQuery.post(() -> discoverPlayback(records, serial, true)))
            Log.w("音频播放恢复查询投递失败");
    }

    private static void updateSourceCoverage(long generation, boolean proven) {
        synchronized (LOCK) {
            if (!active || lifecycleGeneration != generation || sourceCoverageProven == proven)
                return;
            sourceCoverageProven = proven;
            for (var entry : EVIDENCE.entrySet()) {
                Evidence evidence = entry.getValue();
                evidence.stableSourceProven = proven;
                // Losing a previously stable listener must restart the stopped recheck chain.
                if (!proven && evidence.active)
                    enqueueLocked(entry.getKey());
            }
        }
    }

    // Discovery is only a hint. Only the normal, revision-checked query can grant an exemption.
    private static void discoverPlayback(List<AppRecord> records, long serial, boolean retry) {
        synchronized (LOCK) {
            if (!active || restoreSerial != serial)
                return;
        }
        Snapshot discovery = readSnapshot(records, true);
        boolean incomplete = !discovery.trusted;
        int skipped = 0;
        synchronized (LOCK) {
            if (!active || restoreSerial != serial)
                return;
            for (AppRecord record : records) {
                if (record == null)
                    continue;
                incomplete |= !discovery.isSessionComplete(record.getUserId());
                AppState state = record.getAppState();
                if (!AudioPlaybackEvidencePolicy.isRestoreCandidate(record.getUid(), record.getUserId(),
                        record.getPackageName(), EVIDENCE.containsKey(record) || state.isAudio(),
                        state.hasAudioStop(), discovery.activeByUid.keySet(),
                        discovery.activeSessionPackages))
                    continue;
                Evidence evidence = acquireLocked(record);
                if (evidence == null) {
                    skipped++;
                    continue;
                }
                evidence.revision = ++revision;
                publishSnapshot(record, evidence);
                enqueueLocked(record, AudioPlaybackDiagnostics.Counter.ENQUEUE_RESTORE);
            }
            if (skipped > 0)
                warnCapacityLocked("恢复", skipped);
            if (retry && incomplete)
                Handlers.audioQuery.postDelayed(() -> discoverPlayback(records, serial, false), RECHECK_MS);
        }
    }

    public static void onConfigurationChanged(List<AppRecord> records) {
        if (records == null)
            return;
        for (AppRecord record : records) {
            if (record == null)
                continue;
            if (audioAllowed(record)) {
                synchronized (LOCK) {
                    if (!active)
                        return;
                    Evidence evidence = EVIDENCE.get(record);
                    if (evidence != null) {
                        evidence.cancelDefer();
                        publishSnapshot(record, evidence);
                        enqueueLocked(record, AudioPlaybackDiagnostics.Counter.ENQUEUE_EVENT);
                    }
                }
            } else {
                boolean tracked;
                boolean hadAudio = record.getAppState().isAudio()
                        || record.getAppState().hasAudioStop();
                synchronized (LOCK) {
                    Evidence evidence = EVIDENCE.get(record);
                    tracked = evidence != null;
                    if (evidence != null) {
                        evidence.cancelDefer();
                        publishSnapshot(record, evidence);
                    }
                }
                record.getAppState().setAudioStopPending(false);
                record.getAppState().replaceAudioSnapshot(Collections.emptySet(), false);
                schedulePackageSessionCleanup(record.getUserId(), record.getPackageName());
                if (tracked || hadAudio)
                    FreezerHandler.sendFreezeMessageIgnoreMessages(record, "音频豁免关闭");
            }
        }
        // Rebind sessions that were already open when background playback was enabled.
        if (!records.isEmpty())
            Handlers.audio.post(() -> ensureEventListeners(AppService.getAllRecordsSnapshot()));
    }

    public static void onPlayerEvent(AppRecord record, int event, int interfaceId) {
        if (record == null || interfaceId < 0 || !AudioHandler.LISTEN_EVENT.contains(event))
            return;
        synchronized (LOCK) {
            if (!active)
                return;
            // Late STOP/RELEASE events must not recreate an already retired player.
            if (event != AudioHandler.PLAYER_STATE_STARTED && event != AudioHandler.PLAYER_UPDATE_DEVICE_ID
                    && event != AudioHandler.PLAYER_UPDATE_PORT_ID && !EVIDENCE.containsKey(record)
                    && !record.getAppState().isAudio() && !record.getAppState().hasAudioStop())
                return;
            Evidence evidence = acquireLocked(record);
            if (evidence == null) {
                warnCapacityLocked("播放器事件", 1);
                return;
            }
            if (!evidence.playerEvent(event, interfaceId, SystemClock.elapsedRealtime()))
                return;
            AudioPlaybackDiagnostics.count(event == AudioHandler.PLAYER_UPDATE_DEVICE_ID
                    || event == AudioHandler.PLAYER_UPDATE_PORT_ID
                    ? AudioPlaybackDiagnostics.Counter.EVENT_ROUTE
                    : AudioPlaybackDiagnostics.Counter.EVENT_PLAYER);
            evidence.revision = ++revision;
            publishSnapshot(record, evidence);
            enqueueLocked(record, AudioPlaybackDiagnostics.Counter.ENQUEUE_EVENT);
        }
    }

    /** Session state/destroy callbacks already carry the subscription lifecycle generation. */
    static void onSessionChanged(AppRecord record, long generation) {
        if (record == null)
            return;
        synchronized (LOCK) {
            if (!active || generation != lifecycleGeneration)
                return;
            Evidence evidence = EVIDENCE.get(record);
            if (evidence == null)
                evidence = acquireLocked(record);
            if (evidence == null)
                return;
            AudioPlaybackDiagnostics.count(AudioPlaybackDiagnostics.Counter.EVENT_SESSION);
            evidence.invalidateSnapshot();
            evidence.revision = ++revision;
            publishSnapshot(record, evidence);
            enqueueLocked(record, AudioPlaybackDiagnostics.Counter.ENQUEUE_EVENT);
        }
    }

    /** New or replaced process: request one fresh review for audio-active records, never query here. */
    public static void onProcessAdded(AppRecord record) {
        if (record == null)
            return;
        ensureUserListenerFor(record);
        synchronized (LOCK) {
            if (!active)
                return;
            AppState state = record.getAppState();
            Evidence evidence = EVIDENCE.get(record);
            if (evidence == null && !state.isAudio() && !state.hasAudioStop())
                return;
            if (evidence == null)
                evidence = acquireLocked(record);
            if (evidence == null) {
                warnCapacityLocked("进程加入", 1);
                return;
            }
            evidence.invalidateSnapshot();
            evidence.revision = ++revision;
            publishSnapshot(record, evidence);
            enqueueLocked(record, AudioPlaybackDiagnostics.Counter.ENQUEUE_EVENT);
        }
    }

    private static void ensureUserListenerFor(AppRecord record) {
        long generation = lifecycleGeneration();
        if (generation < 0 || !MonitorBinderHub.isBootCompleted())
            return;
        synchronized (EVENT_LOCK) {
            UserSessionListener listener = USER_SESSION_LISTENERS.get(record.getUserId());
            if (listener != null && listener.generation == generation
                    && (listener.seedPending || (listener.covered
                            && !listener.unboundPackages.contains(record.getPackageName()))))
                return;
        }
        try {
            Handlers.audio.post(() -> {
                if (generation == lifecycleGeneration())
                    ensureEventListeners(AppService.getAllRecordsSnapshot());
            });
        } catch (Throwable error) {
            Diagnostics.warn("音频用户监听补注册投递失败", error);
        }
    }

    private static void onSystemConfigChanged(AppRecord record, long generation) {
        if (record == null)
            return;
        synchronized (LOCK) {
            if (!active || generation != lifecycleGeneration)
                return;
            Evidence evidence = EVIDENCE.get(record);
            if (evidence == null)
                evidence = acquireLocked(record);
            if (evidence == null)
                return;
            evidence.invalidateSnapshot();
            evidence.revision = ++revision;
            publishSnapshot(record, evidence);
            enqueueLocked(record, AudioPlaybackDiagnostics.Counter.ENQUEUE_EVENT);
        }
    }

    private static void ensureEventListeners(List<AppRecord> records) {
        long generation = lifecycleGeneration();
        // AudioManager and MediaSessionManager cache a missing service before AMS.systemReady.
        if (generation < 0 || !MonitorBinderHub.isBootCompleted())
            return;
        Context context = null;
        try {
            context = ActivityManagerService.getContext();
        } catch (Throwable error) {
            Diagnostics.warn("音频事件监听缺少 Context", error);
        }
        if (context == null) {
            listenersRegistered = false;
            updateSourceCoverage(generation, false);
            return;
        }
        boolean playback = ensurePlaybackCallback(context, generation);
        Set<Integer> users = new HashSet<>();
        if (records != null) {
            for (AppRecord record : records) {
                if (record != null)
                    users.add(record.getUserId());
            }
        }
        boolean sessions = ensureUserSessionListeners(context, users, generation);
        listenersRegistered = playback && sessions;
        refreshSessionCoverage(generation);
    }

    private static boolean ensurePlaybackCallback(Context context, long generation) {
        synchronized (EVENT_LOCK) {
            if (playbackCallback != null && playbackCallbackGeneration == generation)
                return true;
        }
        AudioManager manager;
        try {
            manager = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
        } catch (Throwable error) {
            Diagnostics.warn("音频播放回调服务不可用", error);
            return false;
        }
        if (manager == null)
            return false;
        unregisterPlaybackCallback();
        AudioManager.AudioPlaybackCallback callback = new AudioManager.AudioPlaybackCallback() {
            @Override
            public void onPlaybackConfigChanged(List<AudioPlaybackConfiguration> configurations) {
                handlePlaybackConfigChanged(configurations, generation);
            }
        };
        try {
            manager.registerAudioPlaybackCallback(callback, Handlers.audio);
        } catch (Throwable error) {
            Diagnostics.warn("音频播放回调注册失败", error);
            return false;
        }
        boolean stale = lifecycleGeneration() != generation;
        synchronized (EVENT_LOCK) {
            if (stale || lifecycleGeneration() != generation) {
                playbackCallback = null;
                playbackCallbackManager = null;
                playbackCallbackGeneration = 0;
            } else {
                playbackCallback = callback;
                playbackCallbackManager = manager;
                playbackCallbackGeneration = generation;
                return true;
            }
        }
        try {
            manager.unregisterAudioPlaybackCallback(callback);
        } catch (Throwable ignored) {
        }
        return false;
    }

    private static void unregisterPlaybackCallback() {
        AudioManager manager;
        AudioManager.AudioPlaybackCallback callback;
        synchronized (EVENT_LOCK) {
            manager = playbackCallbackManager;
            callback = playbackCallback;
            playbackCallback = null;
            playbackCallbackManager = null;
            playbackCallbackGeneration = 0;
        }
        if (manager != null && callback != null) {
            try {
                manager.unregisterAudioPlaybackCallback(callback);
            } catch (Throwable ignored) {
            }
        }
    }

    private static void handlePlaybackConfigChanged(List<AudioPlaybackConfiguration> configurations,
            long generation) {
        if (lifecycleGeneration() != generation)
            return;
        AudioPlaybackDiagnostics.count(AudioPlaybackDiagnostics.Counter.EVENT_SYSTEM);
        Map<Integer, String> current = new HashMap<>();
        if (configurations != null) {
            for (AudioPlaybackConfiguration configuration : configurations) {
                if (configuration == null)
                    continue;
                AudioPlaybackConfigurationReflect reflect =
                        new AudioPlaybackConfigurationReflect(configuration);
                int uid = reflect.getClientUid();
                if (uid < 0)
                    continue;
                int id = reflect.getPlayerInterfaceId();
                int state = reflect.getPlayerState();
                Boolean active = reflect.isActive();
                AudioPlaybackConfigurationReflect.RouteState route = reflect.routeState();
                String signature = id + ":" + state + ":" + active + ":" + route;
                String previous = current.get(uid);
                current.put(uid, previous == null ? signature : previous + "|" + signature);
            }
        }
        Set<Integer> affected = new HashSet<>();
        synchronized (EVENT_LOCK) {
            for (Map.Entry<Integer, String> entry : current.entrySet()) {
                if (!Objects.equals(LAST_PLAYBACK_SIGNATURES.get(entry.getKey()),
                        entry.getValue()))
                    affected.add(entry.getKey());
            }
            for (Integer uid : LAST_PLAYBACK_SIGNATURES.keySet()) {
                if (!current.containsKey(uid))
                    affected.add(uid);
            }
            LAST_PLAYBACK_SIGNATURES.clear();
            LAST_PLAYBACK_SIGNATURES.putAll(current);
        }
        for (int uid : affected) {
            for (AppRecord record : AppService.peekByUid(uid))
                onSystemConfigChanged(record, generation);
        }
    }

    private static final class UserSessionListener implements
            MediaSessionManager.OnActiveSessionsChangedListener {
        final int userId;
        final long generation;
        final MediaSessionManager manager;
        final UserHandle user;
        final Set<String> unboundPackages = new HashSet<>();
        long listRevision;
        volatile boolean seedPending;
        volatile boolean covered;

        UserSessionListener(int userId, long generation, MediaSessionManager manager, UserHandle user) {
            this.userId = userId;
            this.generation = generation;
            this.manager = manager;
            this.user = user;
        }

        // Both live lists and initial results are serialized on Handlers.audio.
        @Override
        public void onActiveSessionsChanged(List<MediaController> controllers) {
            applySessionList(controllers, true);
        }

        private void applySessionList(List<MediaController> controllers, boolean retry) {
            synchronized (EVENT_LOCK) {
                if (USER_SESSION_LISTENERS.get(userId) != this)
                    return;
            }
            long revision = ++listRevision;
            seedPending = false;
            covered = false;
            try {
                if (controllers != null)
                    covered = processActiveSessions(this, controllers);
            } catch (Throwable error) {
                Diagnostics.warn("媒体会话订阅失败", "user=" + userId, error);
            }
            refreshSessionCoverage(generation);
            if (retry && !covered) {
                Handlers.audio.postDelayed(() -> {
                    synchronized (EVENT_LOCK) {
                        if (USER_SESSION_LISTENERS.get(userId) != this)
                            return;
                    }
                    if (listRevision == revision && lifecycleGeneration() == generation)
                        seed(false);
                }, RECHECK_MS);
            }
        }

        void seed(boolean retry) {
            if (seedPending)
                return;
            long expected = ++listRevision;
            covered = false;
            seedPending = Handlers.audioQuery.post(() -> {
                List<MediaController> controllers = null;
                try {
                    controllers = querySessions(manager, user);
                } catch (Throwable error) {
                    Diagnostics.warn("媒体会话初始化失败", "user=" + userId, error);
                }
                List<MediaController> result = controllers;
                Handlers.audio.post(() -> {
                    if (listRevision == expected && lifecycleGeneration() == generation)
                        applySessionList(result, retry);
                });
            });
        }
    }

    private static void refreshSessionCoverage(long generation) {
        boolean covered = listenersRegistered;
        synchronized (EVENT_LOCK) {
            for (UserSessionListener listener : USER_SESSION_LISTENERS.values())
                covered &= listener.covered;
        }
        updateSourceCoverage(generation, covered);
    }

    private static boolean ensureUserSessionListeners(Context context, Set<Integer> users,
            long generation) {
        MediaSessionManager manager;
        try {
            manager = (MediaSessionManager) context.getSystemService(
                    Context.MEDIA_SESSION_SERVICE);
        } catch (Throwable error) {
            Diagnostics.warn("媒体会话监听服务不可用", error);
            return false;
        }
        if (manager == null)
            return false;
        // Remove listeners for users that no longer have managed records.
        List<UserSessionListener> removed = new ArrayList<>();
        synchronized (EVENT_LOCK) {
            List<Integer> staleUsers = new ArrayList<>();
            for (Map.Entry<Integer, UserSessionListener> entry : USER_SESSION_LISTENERS.entrySet()) {
                if (entry.getValue().generation != generation
                        || !users.contains(entry.getKey()))
                    staleUsers.add(entry.getKey());
            }
            for (Integer userId : staleUsers) {
                UserSessionListener listener = USER_SESSION_LISTENERS.remove(userId);
                if (listener != null)
                    removed.add(listener);
            }
        }
        for (UserSessionListener listener : removed) {
            removeUserListener(listener);
            List<AudioSessionSubscriptions.Registration> registrations =
                    SESSION_SUBSCRIPTIONS.removeUser(listener.userId);
            for (AudioSessionSubscriptions.Registration registration : registrations)
                unbindRegistration(registration);
            synchronized (EVENT_LOCK) {
                SESSION_STATES.keySet().removeIf(key -> key.userId() == listener.userId);
            }
        }
        Method addMethod = findActiveSessionsListenerMethod(MediaSessionManager.class);
        Method userHandleOf = CakeReflection.findMethodExactIfExists(
                UserHandle.class, "of", int.class);
        if (addMethod == null || userHandleOf == null) {
            Log.w("媒体会话跨用户监听接口不可用");
            return false;
        }
        boolean allUsersCovered = true;
        for (int userId : users) {
            UserSessionListener existing;
            synchronized (EVENT_LOCK) {
                existing = USER_SESSION_LISTENERS.get(userId);
            }
            if (existing != null) {
                if (!existing.covered || !existing.unboundPackages.isEmpty())
                    existing.seed(true);
                continue;
            }
            UserSessionListener holder;
            try {
                UserHandle user = (UserHandle) userHandleOf.invoke(null, userId);
                holder = new UserSessionListener(userId, generation, manager, user);
                addMethod.invoke(manager, null, user, (Executor) Handlers.audio::post, holder);
            } catch (Throwable error) {
                Diagnostics.warn("媒体会话列表监听注册失败", "user=" + userId, error);
                allUsersCovered = false;
                continue;
            }
            synchronized (EVENT_LOCK) {
                if (lifecycleGeneration() == generation) {
                    USER_SESSION_LISTENERS.put(userId, holder);
                    holder.seed(true);
                    continue;
                }
            }
            removeUserListener(holder);
            allUsersCovered = false;
        }
        return allUsersCovered;
    }

    static Method findActiveSessionsListenerMethod(Class<?> type) {
        return CakeReflection.findMethodExactIfExists(type, "addOnActiveSessionsChangedListener",
                ComponentName.class, UserHandle.class, Executor.class,
                MediaSessionManager.OnActiveSessionsChangedListener.class);
    }

    private static void removeUserListener(UserSessionListener listener) {
        try {
            listener.manager.removeOnActiveSessionsChangedListener(listener);
        } catch (Throwable ignored) {
        }
    }

    private record SessionEntry(Object token, String packageName, int playbackState,
            MediaController controller) {
    }

    private static boolean processActiveSessions(UserSessionListener listener,
            List<MediaController> controllers) {
        int userId = listener.userId;
        long generation = listener.generation;
        if (lifecycleGeneration() != generation)
            return false;
        boolean covered = true;
        Set<String> unbound = new HashSet<>();
        Map<Object, Object> controllersByToken = new LinkedHashMap<>();
        Map<Object, SessionEntry> entriesByToken = new LinkedHashMap<>();
        Set<Object> changedTokens = new HashSet<>();
        for (MediaController controller : controllers) {
            if (controller == null || controller.getSessionToken() == null
                    || controller.getPackageName() == null)
                return false;
            String pkg = controller.getPackageName();
            AppRecord managed = AppService.peek(pkg, userId);
            if (managed == null || managed.getProcessRecords().isEmpty() || !audioAllowed(managed)) {
                unbound.add(pkg);
                continue;
            }
            PlaybackState state = controller.getPlaybackState();
            SessionEntry entry = new SessionEntry(controller.getSessionToken(), pkg,
                    state == null ? -1 : state.getState(), controller);
            controllersByToken.put(entry.token, entry.controller);
            entriesByToken.put(entry.token, entry);
            AudioSessionSubscriptions.Key key = new AudioSessionSubscriptions.Key(userId,
                    entry.token);
            Integer previous;
            synchronized (EVENT_LOCK) {
                previous = SESSION_STATES.get(key);
            }
            if (previous != null && previous != entry.playbackState)
                changedTokens.add(entry.token);
        }
        AudioSessionSubscriptions.Diff diff = SESSION_SUBSCRIPTIONS.diffUser(userId,
                controllersByToken, changedTokens);
        for (AudioSessionSubscriptions.Registration registration : diff.removed)
            unbindRegistration(registration);
        for (Object token : diff.added.keySet()) {
            SessionEntry entry = entriesByToken.get(token);
            AudioSessionSubscriptions.Key key = new AudioSessionSubscriptions.Key(userId, token);
            MediaController.Callback callback = createControllerCallback(key, entry.packageName,
                    generation, entry.controller);
            if (!SESSION_SUBSCRIPTIONS.reserve(key, entry.controller, callback,
                    entry.packageName, generation)) {
                covered = false;
                unbound.add(entry.packageName);
                continue;
            }
            boolean registered = false;
            try {
                entry.controller.registerCallback(callback, Handlers.audio);
                registered = true;
            } catch (Throwable error) {
                Diagnostics.warn("媒体会话回调注册失败", "user=" + userId, error);
            }
            if (!registered) {
                SESSION_SUBSCRIPTIONS.fail(key, generation, entry.controller);
                covered = false;
                unbound.add(entry.packageName);
                continue;
            }
            AudioSessionSubscriptions.Completion completion = SESSION_SUBSCRIPTIONS.complete(
                    key, generation, entry.controller);
            if (completion != AudioSessionSubscriptions.Completion.ACCEPTED) {
                covered = false;
                unbound.add(entry.packageName);
                try {
                    entry.controller.unregisterCallback(callback);
                } catch (Throwable ignored) {
                }
            }
        }
        // Update stored per-token state and invalidate affected packages once per list callback.
        Set<String> affectedPackages = new HashSet<>();
        synchronized (EVENT_LOCK) {
            if (USER_SESSION_LISTENERS.get(userId) != listener)
                return false;
            listener.unboundPackages.clear();
            listener.unboundPackages.addAll(unbound);
            SESSION_STATES.keySet().removeIf(key -> key.userId() == userId
                    && !controllersByToken.containsKey(key.token()));
            for (Map.Entry<Object, SessionEntry> entry : entriesByToken.entrySet()) {
                AudioSessionSubscriptions.Key key = new AudioSessionSubscriptions.Key(userId,
                        entry.getKey());
                // State read before registration can race a transition. Never deduplicate
                // the first callback against that pre-registration value.
                if (diff.added.containsKey(entry.getKey()))
                    SESSION_STATES.remove(key);
                else
                    SESSION_STATES.put(key, entry.getValue().playbackState);
            }
        }
        for (AudioSessionSubscriptions.Registration registration : diff.removed) {
            if (registration.packageName != null)
                affectedPackages.add(registration.packageName);
        }
        for (Object token : changedTokens) {
            SessionEntry entry = entriesByToken.get(token);
            if (entry != null && entry.packageName != null)
                affectedPackages.add(entry.packageName);
        }
        for (Object token : diff.added.keySet()) {
            SessionEntry entry = entriesByToken.get(token);
            if (entry != null && entry.packageName != null)
                affectedPackages.add(entry.packageName);
        }
        for (String packageName : affectedPackages) {
            AppRecord record = AppService.peek(packageName, userId);
            if (record != null && audioAllowed(record))
                onSessionChanged(record, generation);
        }
        return covered;
    }

    private static MediaController.Callback createControllerCallback(
            AudioSessionSubscriptions.Key key, String packageName, long generation,
            MediaController controller) {
        return new MediaController.Callback() {
            @Override
            public void onPlaybackStateChanged(PlaybackState state) {
                if (lifecycleGeneration() != generation
                        || !SESSION_SUBSCRIPTIONS.ownsCallback(key, generation, this))
                    return;
                int playbackState = state == null ? -1 : state.getState();
                boolean changed;
                synchronized (EVENT_LOCK) {
                    Integer previous = SESSION_STATES.put(key, playbackState);
                    changed = previous == null || previous != playbackState;
                }
                if (!changed)
                    return;
                AppRecord record = AppService.peek(packageName, key.userId());
                if (record != null)
                    onSessionChanged(record, generation);
            }

            @Override
            public void onSessionDestroyed() {
                if (lifecycleGeneration() != generation
                        || !SESSION_SUBSCRIPTIONS.ownsCallback(key, generation, this))
                    return;
                AudioSessionSubscriptions.Registration registration =
                        SESSION_SUBSCRIPTIONS.destroy(key, generation, controller);
                if (registration == null)
                    return;
                synchronized (EVENT_LOCK) {
                    SESSION_STATES.remove(key);
                    UserSessionListener listener = USER_SESSION_LISTENERS.get(key.userId());
                    if (listener != null && listener.seedPending) {
                        // Re-read the list rather than re-adding the destroyed token from a late seed.
                        listener.seedPending = false;
                        listener.seed(false);
                    }
                }
                unbindRegistration(registration);
                AppRecord record = AppService.peek(packageName, key.userId());
                if (record != null)
                    onSessionChanged(record, generation);
            }
        };
    }

    private static void unbindRegistration(AudioSessionSubscriptions.Registration registration) {
        if (registration == null)
            return;
        if (registration.controller instanceof MediaController controller
                && registration.callback instanceof MediaController.Callback callback) {
            try {
                controller.unregisterCallback(callback);
            } catch (Throwable ignored) {
            }
        }
    }

    private static void unregisterEventListeners() {
        sourceCoverageProven = false;
        AudioManager manager;
        AudioManager.AudioPlaybackCallback callback;
        List<UserSessionListener> listeners;
        List<AudioSessionSubscriptions.Registration> registrations;
        synchronized (EVENT_LOCK) {
            manager = playbackCallbackManager;
            callback = playbackCallback;
            playbackCallbackManager = null;
            playbackCallback = null;
            playbackCallbackGeneration = 0;
            listeners = new ArrayList<>(USER_SESSION_LISTENERS.values());
            USER_SESSION_LISTENERS.clear();
            LAST_PLAYBACK_SIGNATURES.clear();
            SESSION_STATES.clear();
            registrations = SESSION_SUBSCRIPTIONS.reset();
        }
        if (manager != null && callback != null) {
            try {
                manager.unregisterAudioPlaybackCallback(callback);
            } catch (Throwable ignored) {
            }
        }
        for (UserSessionListener listener : listeners)
            removeUserListener(listener);
        for (AudioSessionSubscriptions.Registration registration : registrations)
            unbindRegistration(registration);
    }

    private static Evidence acquireLocked(AppRecord record) {
        Evidence evidence = EVIDENCE.get(record);
        if (evidence != null && evidence.appState == record.getAppState())
            return evidence;
        if (evidence != null) {
            EVIDENCE.remove(record);
            PENDING.remove(record);
        }
        if (!makeRoom(EVIDENCE.values()))
            return null;
        evidence = new Evidence(record.getAppState(), sourceCoverageProven);
        EVIDENCE.put(record, evidence);
        return evidence;
    }

    // A temporary thaw or foreground transition can cancel the stop callback externally.
    static boolean makeRoom(Collection<Evidence> tracked) {
        if (tracked.size() >= MAX_TRACKED_RECORDS)
            tracked.removeIf(Evidence::canRelease);
        return tracked.size() < MAX_TRACKED_RECORDS;
    }

    private static void releaseIdleLocked(AppRecord record, Evidence evidence) {
        // Keep the immutable snapshot: a queued expiry freeze still checks its revision.
        if (EVIDENCE.get(record) == evidence && evidence.canRelease())
            EVIDENCE.remove(record);
    }

    private static void runStop(AppRecord record, Evidence evidence, Runnable task) {
        try {
            task.run();
        } finally {
            synchronized (LOCK) {
                releaseIdleLocked(record, evidence);
            }
        }
    }

    private static void warnCapacityLocked(String source, int skipped) {
        long now = SystemClock.elapsedRealtime();
        if (now < nextCapacityWarning)
            return;
        nextCapacityWarning = now + 5_000L;
        Log.w("音频播放证据容量已满，已跟踪=" + EVIDENCE.size() + "/" + MAX_TRACKED_RECORDS
                + "，跳过" + source + "=" + skipped);
    }

    /** Called from the freezer worker before audio exemption can take an early return. */
    public static boolean isAudioExempt(AppRecord record) {
        if (record == null)
            return false;
        AppState currentState = record.getAppState();
        AudioEvidenceSnapshot snapshot = record.getAudioEvidenceSnapshot();
        return snapshot != null && snapshot.appState() == currentState
                && snapshot.retainsExemption(SystemClock.elapsedRealtime(), SNAPSHOT_FRESH_MS);
    }

    /**
     * Non-blocking freeze handoff. Production coverage is not proven on a device yet, so the
     * caller keeps the existing bounded recheck/exemption path unless the source is proven.
     */
    public static boolean requestFreezeDefer(AppRecord record, AppState expectedState) {
        if (record == null || expectedState == null || record.getAppState() != expectedState)
            return false;
        if (!stableSourceProven(record))
            return false;
        AudioEvidenceSnapshot snapshot = record.getAudioEvidenceSnapshot();
        if (snapshot == null || snapshot.appState() != expectedState)
            return false;
        if (snapshot.deferActive())
            return true;
        if (snapshot.deferUsed() || !snapshot.hasEvidence()
                || !AudioPlaybackEvidencePolicy.deferEligible(stableSourceProven(record), true,
                        audioAllowed(record), true, snapshot.active(), snapshot.snapshotUnknown(),
                        snapshot.unknownExpired(), snapshot.deferUsed()))
            return false;
        long firstRequestElapsed = SystemClock.elapsedRealtime();
        AudioPlaybackDiagnostics.count(AudioPlaybackDiagnostics.Counter.DEFER_REQUESTED);
        boolean posted;
        try {
            posted = Handlers.audio.post(() -> acceptFreezeDefer(record, expectedState,
                    firstRequestElapsed));
        } catch (Throwable error) {
            posted = false;
            Diagnostics.warn("音频冻结暂缓投递异常", error);
        }
        if (!posted) {
            AudioPlaybackDiagnostics.count(AudioPlaybackDiagnostics.Counter.POST_REJECTED);
            return false;
        }
        return true;
    }

    /** Real-device event coverage is only trusted after the event sources register cleanly. */
    private static boolean stableSourceProven(AppRecord record) {
        return sourceCoverageProven;
    }

    /** Returns the current playback generation for thaw deduplication, or -1 if stale. */
    public static long currentPlaybackGeneration(AppRecord record, AppState expectedState,
            long expectedRevision) {
        synchronized (LOCK) {
            Evidence evidence = EVIDENCE.get(record);
            if (evidence == null || evidence.appState != expectedState
                    || evidence.revision != expectedRevision)
                return -1;
            return evidence.playbackGeneration;
        }
    }

    public static boolean isThawCompleted(AppRecord record, AppState expectedState,
            long expectedRevision, long generation) {
        synchronized (LOCK) {
            Evidence evidence = EVIDENCE.get(record);
            return evidence != null && evidence.appState == expectedState
                    && evidence.revision == expectedRevision
                    && evidence.playbackGeneration == generation
                    && evidence.lastThawGeneration == generation;
        }
    }

    public static void markThawCompleted(AppRecord record, AppState expectedState,
            long expectedRevision, long generation) {
        synchronized (LOCK) {
            Evidence evidence = EVIDENCE.get(record);
            if (evidence != null && evidence.appState == expectedState
                    && evidence.revision == expectedRevision
                    && evidence.playbackGeneration == generation)
                evidence.lastThawGeneration = generation;
        }
    }

    private static void acceptFreezeDefer(AppRecord record, AppState expectedState,
            long firstRequestElapsed) {
        Evidence evidence;
        long deadline;
        long token;
        long generation;
        long now = SystemClock.elapsedRealtime();
        synchronized (LOCK) {
            if (!active || record.getAppState() != expectedState)
                return;
            evidence = EVIDENCE.get(record);
            if (evidence == null || evidence.appState != expectedState
                    || !evidence.canDefer(stableSourceProven(record), audioAllowed(record))) {
                retryFreezeEvaluation(record, expectedState);
                return;
            }
            long start = evidence.beginDefer(firstRequestElapsed, now);
            if (start <= 0) {
                retryFreezeEvaluation(record, expectedState);
                return;
            }
            deadline = start;
            token = evidence.deferToken;
            generation = lifecycleGeneration;
            publishSnapshot(record, evidence);
            enqueueLocked(record, AudioPlaybackDiagnostics.Counter.ENQUEUE_FREEZE);
        }
        AudioPlaybackDiagnostics.count(AudioPlaybackDiagnostics.Counter.DEFER_ACCEPTED);
        long remaining = Math.max(0L, deadline - SystemClock.elapsedRealtime());
        boolean posted = Handlers.audio.postDelayed(() -> deferWatchdog(record, expectedState,
                evidence, token, generation, deadline), remaining);
        if (!posted) {
            AudioPlaybackDiagnostics.count(AudioPlaybackDiagnostics.Counter.POST_REJECTED);
            synchronized (LOCK) {
                if (evidence.deferActive && evidence.deferToken == token)
                    evidence.cancelDefer();
            }
            retryFreezeEvaluation(record, expectedState);
        }
    }

    private static void deferWatchdog(AppRecord record, AppState expectedState, Evidence evidence,
            long token, long generation, long deadline) {
        long now = SystemClock.elapsedRealtime();
        if (now < deadline) {
            boolean reposted = Handlers.audio.postDelayed(() -> deferWatchdog(record, expectedState,
                    evidence, token, generation, deadline), deadline - now);
            if (!reposted)
                expireDeferred(record, expectedState, evidence, token, generation, now, false);
            return;
        }
        expireDeferred(record, expectedState, evidence, token, generation, now, true);
    }

    private static void expireDeferred(AppRecord record, AppState expectedState, Evidence evidence,
            long token, long generation, long now, boolean evaluate) {
        boolean expired = false;
        synchronized (LOCK) {
            if (!active || lifecycleGeneration != generation
                    || record.getAppState() != expectedState || EVIDENCE.get(record) != evidence)
                return;
            if (evidence.deferActive && evidence.deferToken == token
                    && AudioPlaybackEvidencePolicy.deferDeadlineReached(evidence.deferDeadlineElapsed,
                            now)) {
                expired = evidence.expireDefer(now);
                if (expired)
                    publishSnapshot(record, evidence);
            }
        }
        if (!expired)
            return;
        AudioPlaybackDiagnostics.count(AudioPlaybackDiagnostics.Counter.DEFER_EXPIRED);
        if (evaluate)
            retryFreezeEvaluation(record, expectedState);
    }

    private static void retryFreezeEvaluation(AppRecord record, AppState expectedState) {
        FreezerHandler.handler.post(() -> {
            if (record.getAppState() == expectedState)
                FreezerService.freezer(record, expectedState, "音频状态复核结束");
        });
    }

    private static void enqueueLocked(AppRecord record) {
        enqueueLocked(record, AudioPlaybackDiagnostics.Counter.ENQUEUE_EVENT);
    }

    private static void enqueueLocked(AppRecord record,
            AudioPlaybackDiagnostics.Counter source) {
        Evidence evidence = EVIDENCE.get(record);
        if (evidence == null)
            return;
        // PENDING is a subset of the bounded evidence table. Protect the slot through the read.
        evidence.awaitingSnapshot = true;
        PENDING.put(record, Boolean.TRUE);
        AudioPlaybackDiagnostics.count(source);
        if (queryPosted || queryInFlight)
            return;
        queryPosted = true;
        if (!Handlers.audioQuery.post(AudioPlaybackEvidence::runQuery)) {
            AudioPlaybackDiagnostics.count(AudioPlaybackDiagnostics.Counter.POST_REJECTED);
            queryPosted = false;
            PENDING.remove(record);
            evidence.awaitingSnapshot = false;
            long now = SystemClock.elapsedRealtime();
            boolean expired = evidence.applyUnknown(now, 0, evidence.unknownAnchor(now));
            publishSnapshot(record, evidence);
            if (expired)
                FreezerHandler.sendAudioFreezeTask(record, evidence.appState, evidence.revision, "音频豁免结束");
            else
                evidence.scheduleRecheck(Handlers.audio::postDelayed,
                        () -> active && EVIDENCE.get(record) == evidence
                                && record.getAppState() == evidence.appState
                                && audioAllowed(record),
                        () -> enqueueLocked(record, AudioPlaybackDiagnostics.Counter.ENQUEUE_TIMER));
        }
    }

    private static void runQuery() {
        List<AppRecord> targets;
        IdentityHashMap<AppRecord, Long> queryRevisions = new IdentityHashMap<>();
        long serial;
        Set<Integer> observedRouteSnapshot;
        synchronized (LOCK) {
            if (!active) {
                PENDING.clear();
                queryPosted = false;
                return;
            }
            if (queryInFlight) {
                queryPosted = false;
                return;
            }
            targets = new ArrayList<>(PENDING.keySet());
            for (AppRecord record : targets) {
                Evidence evidence = EVIDENCE.get(record);
                if (evidence != null)
                    queryRevisions.put(record, evidence.revision);
            }
            PENDING.clear();
            queryPosted = false;
            if (targets.isEmpty())
                return;
            queryInFlight = true;
            serial = ++querySerial;
            observedRouteSnapshot = new HashSet<>(routeCapabilityObservedUids);
            queryTimeoutRunnable = () -> timeoutQuery(serial, targets, queryRevisions);
            Handlers.audio.postDelayed(queryTimeoutRunnable, QUERY_MAX_MS);
        }

        long queryStart = SystemClock.elapsedRealtime();
        AudioPlaybackDiagnostics.add(AudioPlaybackDiagnostics.Counter.QUERY_BATCH, 1);
        AudioPlaybackDiagnostics.add(AudioPlaybackDiagnostics.Counter.QUERY_TARGET, targets.size());
        Snapshot snapshot = readSnapshot(targets, false, observedRouteSnapshot);
        synchronized (LOCK) {
            if (!active || !queryInFlight || querySerial != serial) {
                AudioPlaybackDiagnostics.count(
                        AudioPlaybackDiagnostics.Counter.STALE_RESULT_DROPPED);
                return;
            }
            queryInFlight = false;
            if (queryTimeoutRunnable != null) {
                Handlers.audio.removeCallbacks(queryTimeoutRunnable);
                queryTimeoutRunnable = null;
            }
            routeCapabilityObservedUids.addAll(snapshot.observedRouteUids);
        }
        if (SystemClock.elapsedRealtime() - queryStart > QUERY_MAX_MS) {
            snapshot = Snapshot.unknown();
            AudioPlaybackDiagnostics.count(AudioPlaybackDiagnostics.Counter.QUERY_TIMEOUT);
        }
        long now = SystemClock.elapsedRealtime();
        for (AppRecord record : targets) {
            if (record == null)
                continue;
            long queryRevision = queryRevisions.getOrDefault(record, -1L);
            Set<Integer> activeIds = snapshot.activeByUid.get(record.getUid());
            boolean uidHasMultiplePackages = AppService.peekByUid(record.getUid()).size() > 1;
            String snapshotPackage = snapshot.packageByUid.get(record.getUid());
            boolean packageMismatch = snapshotPackage != null
                    && !snapshotPackage.equals(record.getPackageName());
            boolean attributionTrusted = snapshot.trusted
                    && !snapshot.unknownAttributionUids.contains(record.getUid())
                    && !uidHasMultiplePackages && !packageMismatch;
            boolean playerActive = activeIds != null && !activeIds.isEmpty();
            boolean playerRouteUnknown = snapshot.unknownRouteUids.contains(record.getUid());
            SessionState session = snapshot.sessions.get(record.getUserId());
            boolean sessionPlaying = session != null
                    && session.playingPackages.contains(record.getPackageName());
            boolean sessionTransitioning = session != null
                    && session.transitioningPackages.contains(record.getPackageName());
            boolean sessionComplete = session != null && session.complete
                    && !sessionTransitioning;
            AudioPlaybackEvidencePolicy.Decision decision = AudioPlaybackEvidencePolicy.decide(
                    attributionTrusted, playerActive, playerRouteUnknown, sessionPlaying,
                    sessionTransitioning, sessionComplete, snapshot.trusted);
            boolean allowed = decision != AudioPlaybackEvidencePolicy.Decision.UNKNOWN
                    && audioAllowed(record);
            Evidence evidence;
            boolean shouldThaw = false;
            boolean stopped = false;
            boolean deferExpired = false;
            boolean expiredUnknown = false;
            boolean deferExpiryHandled = false;
            final long expectedPlaybackGeneration;
            final boolean stopDue;
            final boolean candidateExpired;
            final long stopDeadlineUptime;
            synchronized (LOCK) {
                evidence = EVIDENCE.get(record);
                if (evidence == null)
                    continue;
                if (record.getAppState() != evidence.appState) {
                    EVIDENCE.remove(record);
                    PENDING.remove(record);
                    continue;
                }
                if (evidence.revision != queryRevision) {
                    enqueueLocked(record, AudioPlaybackDiagnostics.Counter.ENQUEUE_EVENT);
                    continue;
                }
                if (evidence.deferActive
                        && AudioPlaybackEvidencePolicy.deferDeadlineReached(
                                evidence.deferDeadlineElapsed, now)) {
                    // The deadline is authoritative even if the audio watchdog has not run yet.
                    deferExpired = evidence.expireDefer(now);
                    if (deferExpired) {
                        publishSnapshot(record, evidence);
                        AudioPlaybackDiagnostics.count(
                                AudioPlaybackDiagnostics.Counter.STALE_RESULT_DROPPED);
                    }
                }
                if (!deferExpired) {
                    evidence.awaitingSnapshot = PENDING.containsKey(record);
                    stopDue = evidence.stopDue;
                    deferExpiryHandled = evidence.deferExpiryHandled;
                    if (decision == AudioPlaybackEvidencePolicy.Decision.UNKNOWN) {
                        expiredUnknown = evidence.applyUnknown(now,
                                snapshot.trusted ? now : 0, evidence.unknownAnchor(now));
                        AudioPlaybackDiagnostics.count(
                                AudioPlaybackDiagnostics.Counter.DECISION_UNKNOWN);
                    } else {
                        expiredUnknown = false;
                        Set<Integer> ids = activeIds == null ? Collections.emptySet() : activeIds;
                        stopped = evidence.applyTrustedSnapshot(new HashSet<>(ids), sessionPlaying, now);
                        shouldThaw = allowed && evidence.active;
                        AudioPlaybackDiagnostics.count(evidence.active
                                ? AudioPlaybackDiagnostics.Counter.DECISION_ACTIVE
                                : AudioPlaybackDiagnostics.Counter.DECISION_INACTIVE);
                        if (stopped && !allowed) {
                            evidence.appState.setAudioStopPending(false);
                        }
                    }
                    // A START can arrive before the freezer worker runs the confirmed stop.
                    expectedPlaybackGeneration = evidence.playbackGeneration;
                    candidateExpired = evidence.candidateExpired;
                    if (stopped && allowed) {
                        long delay = stopDue || candidateExpired ? 0L
                                : FreezerHandler.getFreezeDelayMs();
                        stopDeadlineUptime = SystemClock.uptimeMillis() + Math.max(0L, delay);
                        evidence.appState.setAudioStopDeadline(stopDeadlineUptime);
                        AudioPlaybackDiagnostics.count(
                                AudioPlaybackDiagnostics.Counter.STOP_DEADLINE_SET);
                    } else {
                        stopDeadlineUptime = 0;
                    }
                    publishSnapshot(record, evidence);
                    evidence.scheduleRecheck(Handlers.audio::postDelayed,
                            () -> active && EVIDENCE.get(record) == evidence
                                    && record.getAppState() == evidence.appState && audioAllowed(record),
                            () -> enqueueLocked(record,
                                    AudioPlaybackDiagnostics.Counter.ENQUEUE_TIMER));
                    releaseIdleLocked(record, evidence);
                } else {
                    expectedPlaybackGeneration = evidence.playbackGeneration;
                    stopDue = false;
                    candidateExpired = false;
                    stopDeadlineUptime = 0;
                }
            }

            if (deferExpired) {
                retryFreezeEvaluation(record, evidence.appState);
            } else if (expiredUnknown) {
                if (!deferExpiryHandled)
                    FreezerHandler.sendAudioFreezeTask(record, evidence.appState, queryRevision, "音频豁免结束");
            } else if (shouldThaw) {
                FreezerHandler.sendAudioThawTask(record, evidence.appState, queryRevision);
            } else if (stopped && allowed) {
                // Serialize with a thaw already running on the freezer worker. A RELEASE can
                // invalidate the query revision, but does not undo a confirmed stop.
                final long expectedStopDeadline = stopDeadlineUptime;
                FreezerHandler.handler.post(() -> runStop(record, evidence, () -> evidence.scheduleStop(
                        (task, delay) -> FreezerHandler.postAudioStop(record, evidence.appState,
                                () -> runStop(record, evidence, task), delay),
                        expectedPlaybackGeneration,
                        candidateExpired ? 0 : (stopDue ? 0 : FreezerHandler.getFreezeDelayMs()),
                        () -> active && EVIDENCE.get(record) == evidence
                                && record.getAppState() == evidence.appState,
                        () -> audioAllowed(record), () -> FreezerService.freezer(record, "音频停播"))));
            }
        }
        synchronized (LOCK) {
            if (active && !PENDING.isEmpty() && !queryPosted && !queryInFlight) {
                queryPosted = Handlers.audioQuery.post(AudioPlaybackEvidence::runQuery);
                if (!queryPosted)
                    AudioPlaybackDiagnostics.count(
                            AudioPlaybackDiagnostics.Counter.POST_REJECTED);
            }
        }
    }

    private static void timeoutQuery(long serial, List<AppRecord> targets,
            IdentityHashMap<AppRecord, Long> queryRevisions) {
        List<AppRecord> freezeTasks = new ArrayList<>();
        List<Long> freezeRevisions = new ArrayList<>();
        synchronized (LOCK) {
            if (!active || !queryInFlight || querySerial != serial)
                return;
            queryInFlight = false;
            querySerial++;
            queryTimeoutRunnable = null;
            AudioPlaybackDiagnostics.count(AudioPlaybackDiagnostics.Counter.QUERY_TIMEOUT);
            long now = SystemClock.elapsedRealtime();
            if (now >= nextTimeoutWarning) {
                nextTimeoutWarning = now + 5_000L;
                Log.w("音频播放快照查询超时，本次目标数=" + targets.size());
            }
            for (AppRecord record : targets) {
                Evidence evidence = EVIDENCE.get(record);
                if (evidence == null || evidence.revision != queryRevisions.getOrDefault(record, -1L)
                        || record.getAppState() != evidence.appState)
                    continue;
                evidence.awaitingSnapshot = PENDING.containsKey(record);
                boolean deferHandled = evidence.deferExpiryHandled;
                boolean expired = evidence.applyUnknown(now, 0, evidence.unknownAnchor(now));
                publishSnapshot(record, evidence);
                if (expired) {
                    if (!deferHandled) {
                        freezeTasks.add(record);
                        freezeRevisions.add(evidence.revision);
                    }
                } else if (evidence.needsRecheck()) {
                    evidence.awaitingSnapshot = true;
                    PENDING.put(record, Boolean.TRUE);
                    evidence.scheduleRecheck(Handlers.audio::postDelayed,
                            () -> active && EVIDENCE.get(record) == evidence
                                    && record.getAppState() == evidence.appState
                                    && audioAllowed(record),
                            () -> enqueueLocked(record,
                                    AudioPlaybackDiagnostics.Counter.ENQUEUE_TIMER));
                }
                releaseIdleLocked(record, evidence);
            }
            if (!PENDING.isEmpty() && !queryPosted) {
                queryPosted = Handlers.audioQuery.post(AudioPlaybackEvidence::runQuery);
                if (!queryPosted)
                    AudioPlaybackDiagnostics.count(
                            AudioPlaybackDiagnostics.Counter.POST_REJECTED);
            }
        }
        for (int i = 0; i < freezeTasks.size(); i++) {
            AppRecord record = freezeTasks.get(i);
            FreezerHandler.sendAudioFreezeTask(record, record.getAppState(), freezeRevisions.get(i), "音频豁免结束");
        }
    }

    private static Snapshot readSnapshot(List<AppRecord> targets, boolean discovery) {
        return readSnapshot(targets, discovery, Collections.emptySet());
    }

    private static Snapshot readSnapshot(List<AppRecord> targets, boolean discovery,
            Set<Integer> observedRouteSnapshot) {
        try {
            Context context = ActivityManagerService.getContext();
            if (context == null)
                return Snapshot.unknown();
            AudioManager manager = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
            if (manager == null)
                return Snapshot.unknown();
            List<AudioPlaybackConfiguration> configurations = manager.getActivePlaybackConfigurations();
            if (configurations == null)
                return Snapshot.unknown();

            Snapshot snapshot = new Snapshot(true);
            Set<Integer> targetUids = new HashSet<>();
            Set<Integer> targetUsers = new HashSet<>();
            for (AppRecord record : targets) {
                if (record != null) {
                    if (!discovery)
                        targetUids.add(record.getUid());
                    targetUsers.add(record.getUserId());
                }
            }
            readActiveSessions(context, targetUsers, snapshot);
            Set<Integer> locallyObservedRouteUids = new HashSet<>();
            for (AudioPlaybackConfiguration configuration : configurations) {
                if (configuration == null)
                    continue;
                AudioPlaybackDiagnostics.count(AudioPlaybackDiagnostics.Counter.QUERY_PLAYER_ROW);
                AudioPlaybackConfigurationReflect reflect =
                        new AudioPlaybackConfigurationReflect(configuration);
                int uid = reflect.getClientUid();
                int id = reflect.getPlayerInterfaceId();
                int state = reflect.getPlayerState();
                if (uid < 0 || id < 0 || state != AudioHandler.PLAYER_STATE_STARTED)
                    continue;
                if (!discovery && !targetUids.contains(uid)
                        && (observedRouteSnapshot.contains(uid)
                                || locallyObservedRouteUids.contains(uid))) {
                    // Capability already learned for this UID; skip expensive route parsing.
                    continue;
                }
                Boolean active = reflect.isActive();
                if (!Boolean.TRUE.equals(active))
                    continue;
                if (discovery) {
                    snapshot.activeByUid.computeIfAbsent(uid, ignored -> new HashSet<>()).add(id);
                    continue;
                }
                AudioPlaybackConfigurationReflect.RouteState route = reflect.routeState();
                AudioPlaybackDiagnostics.count(
                        AudioPlaybackDiagnostics.Counter.QUERY_DEVICE_PARSE);
                if (route == AudioPlaybackConfigurationReflect.RouteState.POSITIVE) {
                    locallyObservedRouteUids.add(uid);
                    snapshot.observedRouteUids.add(uid);
                    snapshot.activeByUid.computeIfAbsent(uid, ignored -> new HashSet<>()).add(id);
                    int[] attributes = reflect.getUsageAndContentType();
                    if (attributes == null
                            || !AudioPlaybackEvidencePolicy.isConfirmableMusicUsage(attributes[0],
                                    attributes[1]))
                        snapshot.activePlayerTypes.computeIfAbsent(uid,
                                ignored -> new HashSet<>()).add(-1);
                    else
                        snapshot.activePlayerTypes.computeIfAbsent(uid,
                                ignored -> new HashSet<>()).add(1);
                } else if (route == AudioPlaybackConfigurationReflect.RouteState.EMPTY) {
                    boolean routeSupported = observedRouteSnapshot.contains(uid)
                            || locallyObservedRouteUids.contains(uid);
                    if (!routeSupported)
                        snapshot.unknownRouteUids.add(uid);
                } else {
                    snapshot.unknownRouteUids.add(uid);
                }
            }
            for (int uid : targetUids) {
                String[] packages;
                AudioPlaybackDiagnostics.count(
                        AudioPlaybackDiagnostics.Counter.QUERY_UID_LOOKUP);
                try {
                    packages = ActivityManagerService.getPackagesForUid(uid);
                } catch (Throwable error) {
                    snapshot.unknownAttributionUids.add(uid);
                    Diagnostics.warn("音频播放 UID 归属查询失败", "uid=" + uid, error);
                    continue;
                }
                if (packages == null || packages.length != 1 || packages[0] == null
                        || packages[0].contains(":")) {
                    snapshot.unknownAttributionUids.add(uid);
                } else {
                    snapshot.packageByUid.put(uid, packages[0]);
                }
            }
            if (!discovery && needsConflictProbe(targets, snapshot)) {
                boolean local = false;
                try {
                    local = manager.isMusicActive();
                } catch (Throwable error) {
                    Diagnostics.warn("本地音乐输出状态读取失败", error);
                }
                AudioPlaybackDiagnostics.count(
                        AudioPlaybackDiagnostics.Counter.QUERY_MUSIC_LOCAL);
                Boolean remote = null;
                if (AudioPlaybackEvidencePolicy.shouldReadRemoteMusic(local)) {
                    try {
                        java.lang.reflect.Method remoteMethod = CakeReflection.findMethodExactIfExists(
                                manager.getClass(), "isMusicActiveRemotely");
                        if (remoteMethod != null) {
                            Object value = remoteMethod.invoke(manager);
                            if (value instanceof Boolean)
                                remote = (Boolean) value;
                            AudioPlaybackDiagnostics.count(
                                    AudioPlaybackDiagnostics.Counter.QUERY_MUSIC_REMOTE);
                        }
                    } catch (Throwable error) {
                        Diagnostics.warn("远端音乐输出状态读取失败", error);
                    }
                }
                snapshot.musicProbe = AudioPlaybackEvidencePolicy.weakProbeRequiresReview(
                        local, Boolean.TRUE.equals(remote));
            }
            return snapshot;
        } catch (Throwable throwable) {
            Diagnostics.warn("Audio playback snapshot unavailable", throwable);
            return Snapshot.unknown();
        }
    }

    private static boolean needsConflictProbe(List<AppRecord> targets, Snapshot snapshot) {
        if (!snapshot.trusted)
            return false;
        for (AppRecord record : targets) {
            if (record == null || record.getAppState().isVisible()
                    || snapshot.unknownAttributionUids.contains(record.getUid()))
                continue;
            Set<Integer> active = snapshot.activeByUid.get(record.getUid());
            if (active == null || active.isEmpty())
                continue;
            SessionState session = snapshot.sessions.get(record.getUserId());
            boolean sessionPlaying = session != null
                    && session.playingPackages.contains(record.getPackageName());
            boolean conflict = (session != null && session.complete && !sessionPlaying)
                    || snapshot.unknownRouteUids.contains(record.getUid());
            if (!conflict)
                continue;
            Set<Integer> musicTypes = snapshot.activePlayerTypes.get(record.getUid());
            if (musicTypes == null || musicTypes.contains(-1))
                continue;
            return true;
        }
        return false;
    }

    private static final class SessionState {
        private final Set<String> playingPackages = new HashSet<>();
        private final Set<String> transitioningPackages = new HashSet<>();
        private boolean complete;
    }

    private static final class Snapshot {
        private final boolean trusted;
        private final Map<Integer, Set<Integer>> activeByUid = new HashMap<>();
        private final Map<Integer, String> packageByUid = new HashMap<>();
        private final Set<Integer> unknownAttributionUids = new HashSet<>();
        private final Set<Integer> unknownRouteUids = new HashSet<>();
        private final Set<Integer> observedRouteUids = new HashSet<>();
        private final Map<Integer, Set<Integer>> activePlayerTypes = new HashMap<>();
        private final Map<Integer, Set<String>> activeSessionPackages = new HashMap<>();
        private final Map<Integer, SessionState> sessions = new HashMap<>();
        private Boolean musicProbe;

        private Snapshot(boolean trusted) {
            this.trusted = trusted;
        }

        private static Snapshot unknown() {
            return new Snapshot(false);
        }

        private boolean isSessionComplete(int userId) {
            SessionState session = sessions.get(userId);
            return session != null && session.complete;
        }
    }

    interface DelayedPost {
        boolean postDelayed(Runnable task, long delayMs);
    }

    static final class Evidence {
        private final AppState appState;
        private boolean stableSourceProven;
        private final Set<Integer> candidateIds = new HashSet<>();
        private final Map<Integer, Integer> lastPlayerEvents = new HashMap<>();
        private boolean active;
        private boolean hasAudioEvidence;
        private long candidateSince;
        private long lastTrustedActive;
        private long snapshotAt;
        private long unknownSince;
        private long revision;
        private long playbackGeneration;
        private long lastThawGeneration = -1;
        private boolean stopDue;
        private boolean candidateExpired;
        private boolean snapshotUnknown;
        private boolean unknownExpired;
        private boolean recheckPosted;
        private boolean awaitingSnapshot;
        private long deferDeadlineElapsed;
        private long deferToken;
        private boolean deferActive;
        private boolean deferBudgetUsed;
        private boolean deferExpiryHandled;

        Evidence(AppState appState) {
            this(appState, false);
        }

        Evidence(AppState appState, boolean stableSourceProven) {
            this.appState = appState;
            this.stableSourceProven = stableSourceProven;
        }

        AudioEvidenceSnapshot snapshot() {
            return new AudioEvidenceSnapshot(active, hasAudioEvidence, snapshotUnknown, unknownExpired,
                    deferActive, deferBudgetUsed, candidateSince, unknownSince, snapshotAt,
                    revision, appState);
        }

        boolean canRelease() {
            boolean failedWithoutHistory = snapshotUnknown && unknownSince == 0
                    && !hasAudioEvidence;
            return !awaitingSnapshot && !deferActive
                    && (snapshotAt != 0 || failedWithoutHistory)
                    && (!snapshotUnknown || unknownExpired || unknownSince == 0)
                    && !hasAudioEvidence && !stopDue && !appState.hasAudioStop();
        }

        long unknownAnchor(long ignoredNow) {
            if (unknownSince != 0)
                return unknownSince;
            if (lastTrustedActive != 0)
                return lastTrustedActive;
            return candidateSince;
        }

        boolean applyUnknown(long now, long observedAt, long anchor) {
            if (unknownExpired)
                return false;
            if (unknownSince == 0 && anchor > 0)
                unknownSince = anchor;
            snapshotUnknown = true;
            snapshotAt = observedAt;
            if (unknownSince == 0
                    || !AudioPlaybackEvidencePolicy.unknownExpired(unknownSince, now))
                return false;
            active = false;
            hasAudioEvidence = false;
            unknownExpired = true;
            stopDue = false;
            candidateExpired = false;
            lastTrustedActive = 0;
            candidateSince = 0;
            candidateIds.clear();
            snapshotAt = now;
            cancelDefer();
            appState.replaceAudioSnapshot(Collections.emptySet(), false);
            appState.setAudioStopPending(false);
            return true;
        }

        boolean playerEvent(int event, int interfaceId, long now) {
            boolean stateEvent = event != AudioHandler.PLAYER_UPDATE_DEVICE_ID
                    && event != AudioHandler.PLAYER_UPDATE_PORT_ID;
            if (stateEvent) {
                Integer previous = lastPlayerEvents.put(interfaceId, event);
                if (previous != null && previous == event)
                    return false;
            }
            if (event == AudioHandler.PLAYER_STATE_STARTED) {
                playbackGeneration++;
                boolean newCandidate = candidateIds.add(interfaceId);
                if (newCandidate && unknownExpired) {
                    unknownExpired = false;
                    unknownSince = 0;
                    active = false;
                }
                hasAudioEvidence = true;
                if (newCandidate && candidateSince == 0)
                    candidateSince = now;
            } else if (event == AudioHandler.PLAYER_STATE_PAUSED
                    || event == AudioHandler.PLAYER_STATE_STOPPED
                    || event == AudioHandler.PLAYER_STATE_RELEASED
                    || event == AudioHandler.PLAYER_STATE_IDLE) {
                candidateIds.remove(interfaceId);
                if (candidateIds.isEmpty())
                    candidateSince = 0;
            } else if (!stateEvent) {
                // Route/port updates always invalidate, even for the same state.
            } else {
                return false;
            }
            invalidateSnapshot();
            return true;
        }

        void invalidateSnapshot() {
            snapshotAt = 0;
            snapshotUnknown = true;
            if (!unknownExpired && unknownSince == 0)
                unknownSince = lastTrustedActive;
        }

        boolean applyTrustedSnapshot(Set<Integer> ids, boolean sessionActive, long now) {
            boolean wasPlaying = appState.isAudio();
            boolean hadCandidate = candidateSince != 0;
            boolean candidateTimedOut = hadCandidate && now - candidateSince >= START_GRACE_MS;
            active = !ids.isEmpty() || sessionActive;
            unknownSince = 0;
            unknownExpired = false;
            snapshotAt = now;
            snapshotUnknown = false;
            candidateExpired = false;
            if (active) {
                // A session-only resume has no AudioTrack START to renew the thaw generation.
                if (sessionActive && !wasPlaying && !hadCandidate)
                    playbackGeneration++;
                lastTrustedActive = now;
                stopDue = false;
                deferActive = false;
                deferDeadlineElapsed = 0;
                deferToken++;
                deferBudgetUsed = false;
                deferExpiryHandled = false;
                candidateSince = 0;
                candidateIds.clear();
                hasAudioEvidence = true;
                appState.replaceAudioSnapshot(ids, true);
                return false;
            }
            lastTrustedActive = 0;
            boolean onlyCandidateExpired = false;
            if (candidateTimedOut) {
                candidateSince = 0;
                candidateIds.clear();
                onlyCandidateExpired = true;
            }
            hasAudioEvidence = !candidateIds.isEmpty();
            // Keep the last confirmed playback through a track gap, but never promote a START alone.
            appState.replaceAudioSnapshot(ids, wasPlaying && hasAudioEvidence);
            if (active)
                stopDue = false;
            if (hasAudioEvidence) {
                candidateExpired = false;
                return false;
            }
            if (wasPlaying || stopDue || appState.hasRestoredAudioStop()) {
                candidateExpired = false;
                stopDue = false;
                appState.setAudioStopPending(true);
                return true;
            }
            if (onlyCandidateExpired && !appState.hasAudioStop()) {
                // START-only candidate expiry restores the already-due freeze evaluation without
                // inventing a full user delay or a confirmed-stop obligation.
                candidateExpired = true;
                return true;
            }
            return false;
        }

        long playbackGeneration() {
            synchronized (LOCK) {
                return playbackGeneration;
            }
        }

        boolean candidateExpired() {
            return candidateExpired;
        }

        boolean canDefer(boolean stableSourceProven, boolean configAllowed) {
            return AudioPlaybackEvidencePolicy.deferEligible(stableSourceProven, true,
                    configAllowed, snapshotAt != 0, lastTrustedActive != 0, snapshotUnknown,
                    unknownExpired, deferBudgetUsed);
        }

        /** Returns the fixed deadline for this round, or 0 when no budget is available. */
        long beginDefer(long firstRequestElapsed, long now) {
            if (deferActive)
                return deferDeadlineElapsed;
            if (deferBudgetUsed || firstRequestElapsed <= 0)
                return 0;
            deferBudgetUsed = true;
            deferActive = true;
            deferDeadlineElapsed = firstRequestElapsed + DEFER_BUDGET_MS;
            deferExpiryHandled = false;
            deferToken++;
            return deferDeadlineElapsed;
        }

        void cancelDefer() {
            if (deferActive || deferDeadlineElapsed != 0) {
                deferActive = false;
                deferDeadlineElapsed = 0;
                deferToken++;
            }
        }

        boolean expireDefer(long now) {
            if (!deferActive || now < deferDeadlineElapsed)
                return false;
            deferActive = false;
            deferDeadlineElapsed = 0;
            deferToken++;
            deferExpiryHandled = true;
            return true;
        }

        boolean deferExpiryHandled() {
            return deferExpiryHandled;
        }

        void scheduleStop(DelayedPost queue, long expectedPlaybackGeneration, long delayMs,
                BooleanSupplier isCurrent, BooleanSupplier allowed, Runnable freeze) {
            synchronized (LOCK) {
                if (!isCurrent.getAsBoolean())
                    return;
                long effectiveDelay = delayMs;
                long deadline = appState.getAudioStopDeadline();
                if (deadline > 0)
                    effectiveDelay = Math.max(0L, deadline - SystemClock.uptimeMillis());
                if (appState.isVisible() || (appState.isAudio() && allowed.getAsBoolean())
                        || !queue.postDelayed(() -> {
                    synchronized (LOCK) {
                        if (!isCurrent.getAsBoolean())
                            return;
                        if (!appState.isVisible() && allowed.getAsBoolean() && !appState.isAudio()
                                && playbackGeneration != expectedPlaybackGeneration
                                && (snapshotUnknown || hasAudioEvidence)) {
                            // Keep the elapsed deadline until the resumed player is resolved.
                            stopDue = true;
                            return;
                        }
                        appState.setAudioStopPending(false);
                        if (appState.isVisible() || (appState.isAudio() && allowed.getAsBoolean()))
                            return;
                    }
                    freeze.run();
                }, effectiveDelay))
                    appState.setAudioStopPending(false);
            }
        }

        private boolean needsRecheck() {
            return needsRecheck(stableSourceProven);
        }

        boolean needsRecheck(boolean stableSourceProven) {
            return AudioPlaybackEvidencePolicy.needsRecheck(stableSourceProven, active,
                    snapshotUnknown, candidateSince, unknownSince, unknownExpired);
        }

        // Under LOCK. Keep the earliest timer; player events still enqueue immediately.
        void scheduleRecheck(DelayedPost queue, BooleanSupplier isCurrent, Runnable enqueue) {
            if (recheckPosted || !needsRecheck())
                return;
            recheckPosted = queue.postDelayed(() -> {
                synchronized (LOCK) {
                    recheckPosted = false;
                    if (needsRecheck() && isCurrent.getAsBoolean())
                        enqueue.run();
                }
            }, RECHECK_MS);
        }
    }

    @SuppressWarnings("unchecked")
    private static List<MediaController> querySessions(MediaSessionManager manager, UserHandle user)
            throws ReflectiveOperationException {
        Method query = CakeReflection.findMethodExactIfExists(MediaSessionManager.class,
                "getActiveSessionsForUser", ComponentName.class, UserHandle.class);
        if (query == null)
            throw new NoSuchMethodException("getActiveSessionsForUser");
        return (List<MediaController>) query.invoke(manager, null, user);
    }

    private static void readActiveSessions(Context context, Set<Integer> userIds,
            Snapshot snapshot) {
        MediaSessionManager sessionManager = (MediaSessionManager) context.getSystemService(
                Context.MEDIA_SESSION_SERVICE);
        if (sessionManager == null)
            return;
        Method userHandleOf = CakeReflection.findMethodExactIfExists(
                UserHandle.class, "of", int.class);
        if (userHandleOf == null)
            return;
        for (int userId : userIds) {
            SessionState state = new SessionState();
            snapshot.sessions.put(userId, state);
            AudioPlaybackDiagnostics.add(
                    AudioPlaybackDiagnostics.Counter.QUERY_SESSION_ROW, 1);
            try {
                UserHandle user = (UserHandle) userHandleOf.invoke(null, userId);
                List<MediaController> controllers = querySessions(sessionManager, user);
                if (controllers == null)
                    continue;
                for (MediaController controller : controllers) {
                    if (controller == null || controller.getPackageName() == null)
                        continue;
                    AudioPlaybackDiagnostics.count(
                            AudioPlaybackDiagnostics.Counter.QUERY_CONTROLLER);
                    PlaybackState playbackState = controller.getPlaybackState();
                    if (playbackState == null) {
                        // An unreadable session cannot confirm a stop for its owner.
                        state.transitioningPackages.add(controller.getPackageName());
                        continue;
                    }
                    int playback = playbackState.getState();
                    if (playback == PlaybackState.STATE_PLAYING) {
                        state.playingPackages.add(controller.getPackageName());
                        snapshot.activeSessionPackages.computeIfAbsent(userId,
                                ignored -> new HashSet<>()).add(controller.getPackageName());
                    } else if (playback == PlaybackState.STATE_BUFFERING
                            || playback == PlaybackState.STATE_CONNECTING) {
                        state.transitioningPackages.add(controller.getPackageName());
                    }
                }
                state.complete = true;
            } catch (Throwable throwable) {
                // Preserve verified PLAYING results from earlier entries; never infer stop.
                state.complete = false;
                Diagnostics.warn("Active media session snapshot unavailable", "user=" + userId,
                        throwable);
            }
        }
    }
}
