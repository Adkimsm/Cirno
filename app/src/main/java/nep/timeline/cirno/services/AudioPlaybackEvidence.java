package nep.timeline.cirno.services;

import android.content.Context;
import android.media.AudioManager;
import android.media.AudioPlaybackConfiguration;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.os.SystemClock;
import android.os.UserHandle;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BooleanSupplier;

import nep.timeline.cirno.configs.checkers.AppConfigs;
import nep.timeline.cirno.entity.AudioEvidenceSnapshot;
import nep.timeline.cirno.entity.AppRecord;
import nep.timeline.cirno.entity.AppState;
import nep.timeline.cirno.handlers.AudioHandler;
import nep.timeline.cirno.log.Log;
import nep.timeline.cirno.log.Diagnostics;
import nep.timeline.cirno.reflect.CakeReflection;
import nep.timeline.cirno.threads.FreezerHandler;
import nep.timeline.cirno.threads.Handlers;
import nep.timeline.cirno.virtuals.AudioPlaybackConfigurationReflect;

/** Bounded, asynchronous reconciliation of player events against the system audio snapshot. */
public final class AudioPlaybackEvidence {
    private static final int MAX_TRACKED_RECORDS = 256;
    private static final long SNAPSHOT_FRESH_MS = 750L;
    private static final long START_GRACE_MS = AudioPlaybackEvidencePolicy.START_GRACE_MS;
    private static final long RECHECK_MS = 250L;
    private static final long QUERY_MAX_MS = 1_500L;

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

    private AudioPlaybackEvidence() {
    }

    public static void start() {
        synchronized (LOCK) {
            active = true;
            routeCapabilityObservedUids.clear();
            EVIDENCE.clear();
            PENDING.clear();
            queryPosted = false;
            queryInFlight = false;
            querySerial++;
            revision++;
        }
    }

    public static void stopForHotReload() {
        synchronized (LOCK) {
            active = false;
            EVIDENCE.clear();
            PENDING.clear();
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
    }

    public static void forget(AppRecord record) {
        if (record == null)
            return;
        synchronized (LOCK) {
            if (EVIDENCE.remove(record) != null)
                FreezerHandler.removeAppMessage(record);
            PENDING.remove(record);
            record.setAudioEvidenceSnapshot(AudioEvidenceSnapshot.inactive());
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
        return snapshot != null && snapshot.active() && snapshot.revision() == expectedRevision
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

    private static void publishSnapshot(AppRecord record, Evidence evidence) {
        record.setAudioEvidenceSnapshot(evidence.snapshot());
    }

    public static void refreshAll(List<AppRecord> records) {
        if (records == null)
            return;
        synchronized (LOCK) {
            if (!active)
                return;
            for (AppRecord record : records) {
                if (record == null)
                    continue;
                if (!EVIDENCE.containsKey(record) && EVIDENCE.size() >= MAX_TRACKED_RECORDS)
                    {
                        Log.w("Audio evidence capacity reached during restore; remaining records stay unknown");
                        break;
                    }
                EVIDENCE.computeIfAbsent(record,
                        ignored -> new Evidence(record.getAppState())).revision = ++revision;
                publishSnapshot(record, EVIDENCE.get(record));
                enqueueLocked(record);
            }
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
                    if (evidence != null)
                        enqueueLocked(record);
                }
            } else if (record.getAppState().isAudio()) {
                FreezerHandler.sendFreezeMessageIgnoreMessages(record);
            }
        }
    }

    public static void onPlayerEvent(AppRecord record, int event, int interfaceId) {
        if (record == null || interfaceId < 0)
            return;
        synchronized (LOCK) {
            if (!active)
                return;
            Evidence evidence = EVIDENCE.get(record);
            if (evidence == null) {
                if (EVIDENCE.size() >= MAX_TRACKED_RECORDS) {
                    Log.w("Audio evidence capacity reached; snapshot marked unknown");
                    return;
                }
                evidence = new Evidence(record.getAppState());
                EVIDENCE.put(record, evidence);
            }
            if (!evidence.playerEvent(event, interfaceId, SystemClock.elapsedRealtime()))
                return;
            evidence.revision = ++revision;
            publishSnapshot(record, evidence);
            enqueueLocked(record);
        }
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

    private static void enqueueLocked(AppRecord record) {
        if (!PENDING.containsKey(record) && PENDING.size() >= MAX_TRACKED_RECORDS) {
            Evidence evidence = EVIDENCE.get(record);
            if (evidence != null && evidence.unknownSince == 0)
                evidence.unknownSince = SystemClock.elapsedRealtime();
            return;
        }
        PENDING.put(record, Boolean.TRUE);
        if (queryPosted || queryInFlight)
            return;
        queryPosted = true;
        if (!Handlers.audioQuery.post(AudioPlaybackEvidence::runQuery)) {
            queryPosted = false;
            PENDING.remove(record);
            Evidence evidence = EVIDENCE.get(record);
            if (evidence != null && evidence.unknownSince == 0)
                evidence.unknownSince = SystemClock.elapsedRealtime();
        }
    }

    private static void runQuery() {
        List<AppRecord> targets;
        IdentityHashMap<AppRecord, Long> queryRevisions = new IdentityHashMap<>();
        long serial;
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
            queryTimeoutRunnable = () -> timeoutQuery(serial, targets, queryRevisions);
            Handlers.audio.postDelayed(queryTimeoutRunnable, QUERY_MAX_MS);
        }

        long queryStart = SystemClock.elapsedRealtime();
        Snapshot snapshot = readSnapshot(targets);
        synchronized (LOCK) {
            if (!active || !queryInFlight || querySerial != serial)
                return;
            queryInFlight = false;
            if (queryTimeoutRunnable != null) {
                Handlers.audio.removeCallbacks(queryTimeoutRunnable);
                queryTimeoutRunnable = null;
            }
        }
        if (SystemClock.elapsedRealtime() - queryStart > QUERY_MAX_MS)
            snapshot = Snapshot.unknown();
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
            boolean noPlayerEvidence = activeIds == null || activeIds.isEmpty();
            boolean sessionUnavailable = !snapshot.sessionSnapshotUsers.contains(record.getUserId());
            boolean sessionActive = snapshot.activeSessionPackages
                    .getOrDefault(record.getUserId(), Collections.emptySet())
                    .contains(record.getPackageName());
            boolean unknown = !snapshot.trusted || snapshot.unknownUids.contains(record.getUid())
                    || uidHasMultiplePackages || packageMismatch
                    || AudioPlaybackEvidencePolicy.shouldWaitForMediaSession(!noPlayerEvidence,
                            !sessionUnavailable, sessionActive);
            boolean allowed = !unknown && audioAllowed(record);
            Evidence evidence;
            boolean shouldThaw = false;
            boolean stopped = false;
            boolean expiredUnknown;
            final long expectedPlaybackGeneration;
            final boolean stopDue;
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
                    enqueueLocked(record);
                    continue;
                }
                stopDue = evidence.stopDue;
                if (unknown) {
                    expiredUnknown = evidence.applyUnknown(now, snapshot.trusted ? now : 0,
                            snapshot.trusted ? evidence.unknownAnchor(now) : now);
                } else {
                    expiredUnknown = false;
                    Set<Integer> ids = activeIds == null ? Collections.emptySet() : activeIds;
                    stopped = evidence.applyTrustedSnapshot(ids, sessionActive, now);
                    shouldThaw = allowed && evidence.active;
                    if (stopped && !allowed)
                        evidence.appState.setAudioStopPending(false);
                }
                // A START can arrive before the freezer worker runs the confirmed stop.
                expectedPlaybackGeneration = evidence.playbackGeneration;
                publishSnapshot(record, evidence);
                evidence.scheduleRecheck(Handlers.audioQuery::postDelayed,
                        () -> active && EVIDENCE.get(record) == evidence
                                && record.getAppState() == evidence.appState && audioAllowed(record),
                        () -> enqueueLocked(record));
            }

            if (expiredUnknown) {
                FreezerHandler.sendAudioFreezeTask(record, evidence.appState, queryRevision);
            } else if (shouldThaw) {
                FreezerHandler.sendAudioThawTask(record, evidence.appState, queryRevision);
            } else if (stopped && allowed) {
                // Serialize with a thaw already running on the freezer worker. A RELEASE can
                // invalidate the query revision, but does not undo a confirmed stop.
                FreezerHandler.handler.post(() -> evidence.scheduleStop(
                        (task, delay) -> FreezerHandler.postAudioStop(record, evidence.appState, task, delay),
                        expectedPlaybackGeneration, stopDue ? 0 : FreezerHandler.getFreezeDelayMs(),
                        () -> active && EVIDENCE.get(record) == evidence
                                && record.getAppState() == evidence.appState,
                        () -> audioAllowed(record), () -> FreezerService.freezer(record)));
            }
        }
        synchronized (LOCK) {
            if (active && !PENDING.isEmpty() && !queryPosted && !queryInFlight) {
                queryPosted = Handlers.audioQuery.post(AudioPlaybackEvidence::runQuery);
            }
        }
    }

    private static void timeoutQuery(long serial, List<AppRecord> targets,
            IdentityHashMap<AppRecord, Long> queryRevisions) {
        synchronized (LOCK) {
            if (!active || !queryInFlight || querySerial != serial)
                return;
            queryInFlight = false;
            querySerial++;
            queryTimeoutRunnable = null;
            long now = SystemClock.elapsedRealtime();
            for (AppRecord record : targets) {
                Evidence evidence = EVIDENCE.get(record);
                if (evidence == null || evidence.revision != queryRevisions.getOrDefault(record, -1L)
                        || record.getAppState() != evidence.appState)
                    continue;
                boolean expired = evidence.applyUnknown(now, 0, evidence.unknownAnchor(now));
                publishSnapshot(record, evidence);
                if (expired)
                    FreezerHandler.sendAudioFreezeTask(record, evidence.appState, evidence.revision);
                else if (evidence.needsRecheck())
                    PENDING.put(record, Boolean.TRUE);
            }
            if (!PENDING.isEmpty() && !queryPosted) {
                queryPosted = Handlers.audioQuery.post(AudioPlaybackEvidence::runQuery);
            }
        }
    }

    private static Snapshot readSnapshot(List<AppRecord> targets) {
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
                    targetUids.add(record.getUid());
                    targetUsers.add(record.getUserId());
                }
            }
            readActiveSessions(context, targetUsers, snapshot);
            Set<Integer> snapshotUids = new HashSet<>(targetUids);
            for (AudioPlaybackConfiguration configuration : configurations) {
                if (configuration == null)
                    continue;
                AudioPlaybackConfigurationReflect reflect =
                        new AudioPlaybackConfigurationReflect(configuration);
                int uid = reflect.getClientUid();
                if (uid >= 0)
                    snapshotUids.add(uid);
                int id = reflect.getPlayerInterfaceId();
                int state = reflect.getPlayerState();
                if (uid < 0 || id < 0 || state != AudioHandler.PLAYER_STATE_STARTED)
                    continue;
                Boolean active = reflect.isActive();
                if (!Boolean.TRUE.equals(active))
                    continue;
                Boolean hasOutput = reflect.hasOutputRoute();
                if (hasOutput == null) {
                    snapshot.unknownUids.add(uid);
                } else if (hasOutput) {
                    synchronized (LOCK) {
                        routeCapabilityObservedUids.add(uid);
                    }
                    snapshot.activeByUid.computeIfAbsent(uid, ignored -> new HashSet<>()).add(id);
                } else {
                    boolean routeSupported;
                    synchronized (LOCK) {
                        routeSupported = routeCapabilityObservedUids.contains(uid);
                    }
                    if (!routeSupported)
                        snapshot.unknownUids.add(uid);
                }
            }
            for (int uid : snapshotUids) {
                if (!targetUids.contains(uid))
                    continue;
                String[] packages;
                try {
                    packages = ActivityManagerService.getPackagesForUid(uid);
                } catch (Throwable error) {
                    snapshot.unknownUids.add(uid);
                    Diagnostics.warn("音频播放 UID 归属查询失败", "uid=" + uid, error);
                    continue;
                }
                if (packages == null || packages.length != 1 || packages[0] == null
                        || packages[0].contains(":")) {
                    snapshot.unknownUids.add(uid);
                } else {
                    snapshot.packageByUid.put(uid, packages[0]);
                }
            }
            return snapshot;
        } catch (Throwable throwable) {
            Diagnostics.warn("Audio playback snapshot unavailable", throwable);
            return Snapshot.unknown();
        }
    }

    private static final class Snapshot {
        private final boolean trusted;
        private final Map<Integer, Set<Integer>> activeByUid = new HashMap<>();
        private final Map<Integer, String> packageByUid = new HashMap<>();
        private final Set<Integer> unknownUids = new HashSet<>();
        private final Map<Integer, Set<String>> activeSessionPackages = new HashMap<>();
        private final Set<Integer> sessionSnapshotUsers = new HashSet<>();

        private Snapshot(boolean trusted) {
            this.trusted = trusted;
        }

        private static Snapshot unknown() {
            return new Snapshot(false);
        }
    }

    interface DelayedPost {
        boolean postDelayed(Runnable task, long delayMs);
    }

    static final class Evidence {
        private final AppState appState;
        private final Set<Integer> candidateIds = new HashSet<>();
        private boolean active;
        private boolean hasAudioEvidence;
        private long candidateSince;
        private long lastTrustedActive;
        private long snapshotAt;
        private long unknownSince;
        private long revision;
        private long playbackGeneration;
        private boolean stopDue;
        private boolean snapshotUnknown;
        private boolean unknownExpired;
        private boolean recheckPosted;

        Evidence(AppState appState) {
            this.appState = appState;
        }

        AudioEvidenceSnapshot snapshot() {
            return new AudioEvidenceSnapshot(active, hasAudioEvidence, snapshotUnknown, unknownExpired,
                    candidateSince, unknownSince, snapshotAt, revision, appState);
        }

        long unknownAnchor(long now) {
            return lastTrustedActive != 0 ? lastTrustedActive : (candidateSince != 0 ? candidateSince : now);
        }

        boolean applyUnknown(long now, long observedAt, long anchor) {
            if (unknownExpired)
                return false;
            if (unknownSince == 0)
                unknownSince = anchor;
            snapshotUnknown = true;
            snapshotAt = observedAt;
            if (!AudioPlaybackEvidencePolicy.unknownExpired(unknownSince, now))
                return false;
            active = false;
            hasAudioEvidence = false;
            unknownExpired = true;
            stopDue = false;
            lastTrustedActive = 0;
            candidateSince = 0;
            candidateIds.clear();
            snapshotAt = now;
            appState.replaceAudioSnapshot(Collections.emptySet(), false);
            appState.setAudioStopPending(false);
            return true;
        }

        boolean playerEvent(int event, int interfaceId, long now) {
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
            } else if (event != AudioHandler.PLAYER_UPDATE_DEVICE_ID
                    && event != AudioHandler.PLAYER_UPDATE_PORT_ID) {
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
            active = !ids.isEmpty() || sessionActive;
            unknownSince = 0;
            unknownExpired = false;
            snapshotAt = now;
            snapshotUnknown = false;
            lastTrustedActive = active ? now : 0;
            if (!active && (candidateSince == 0 || now - candidateSince >= START_GRACE_MS)) {
                candidateSince = 0;
                candidateIds.clear();
            }
            hasAudioEvidence = active || !candidateIds.isEmpty();
            // Keep the last confirmed playback through a track gap, but never promote a START alone.
            boolean wasPlaying = appState.isAudio();
            appState.replaceAudioSnapshot(ids, active || (wasPlaying && hasAudioEvidence));
            if (active)
                stopDue = false;
            if (hasAudioEvidence || (!wasPlaying && !stopDue && !appState.hasRestoredAudioStop()))
                return false;
            stopDue = false;
            appState.setAudioStopPending(true);
            return true;
        }

        long playbackGeneration() {
            synchronized (LOCK) {
                return playbackGeneration;
            }
        }

        void scheduleStop(DelayedPost queue, long expectedPlaybackGeneration, long delayMs,
                BooleanSupplier isCurrent, BooleanSupplier allowed, Runnable freeze) {
            synchronized (LOCK) {
                if (!isCurrent.getAsBoolean())
                    return;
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
                }, delayMs))
                    appState.setAudioStopPending(false);
            }
        }

        private boolean needsRecheck() {
            return !unknownExpired && (active || candidateSince != 0 || unknownSince != 0);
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

    private static void readActiveSessions(Context context, Set<Integer> userIds,
            Snapshot snapshot) {
        MediaSessionManager sessionManager = (MediaSessionManager) context.getSystemService(
                Context.MEDIA_SESSION_SERVICE);
        if (sessionManager == null)
            return;
        java.lang.reflect.Method query = CakeReflection.findMethodExactIfExists(
                sessionManager.getClass(), "getActiveSessionsForUser",
                android.content.ComponentName.class, UserHandle.class);
        java.lang.reflect.Method userHandleOf = CakeReflection.findMethodExactIfExists(
                UserHandle.class, "of", int.class);
        if (query == null || userHandleOf == null)
            return;
        for (int userId : userIds) {
            try {
                UserHandle user = (UserHandle) userHandleOf.invoke(null, userId);
                Object value = query.invoke(sessionManager, null, user);
                if (!(value instanceof List<?> controllers))
                    continue;
                snapshot.sessionSnapshotUsers.add(userId);
                for (Object item : controllers) {
                    if (!(item instanceof MediaController controller)
                            || controller.getPackageName() == null)
                        continue;
                    PlaybackState playbackState = controller.getPlaybackState();
                    if (playbackState != null
                            && playbackState.getState() == PlaybackState.STATE_PLAYING) {
                        snapshot.activeSessionPackages.computeIfAbsent(userId,
                                ignored -> new HashSet<>()).add(controller.getPackageName());
                    }
                }
            } catch (Throwable throwable) {
                Diagnostics.warn("Active media session snapshot unavailable", "user=" + userId, throwable);
            }
        }
    }
}
