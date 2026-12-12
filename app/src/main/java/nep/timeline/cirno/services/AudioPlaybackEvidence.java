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

import nep.timeline.cirno.configs.checkers.AppConfigs;
import nep.timeline.cirno.entity.AudioEvidenceSnapshot;
import nep.timeline.cirno.entity.AppRecord;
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
    private static final long UNKNOWN_MAX_MS = AudioPlaybackEvidencePolicy.UNKNOWN_MAX_MS;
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
            EVIDENCE.remove(record);
            PENDING.remove(record);
            record.setAudioEvidenceSnapshot(AudioEvidenceSnapshot.inactive());
        }
    }

    public static boolean isCurrentActive(AppRecord record,
            nep.timeline.cirno.entity.AppState expectedState, long expectedRevision) {
        if (!AppConfigs.isBackgroundPlayAllowed(record.getPackageName(), record.getUserId())
                || AppConfigs.isBlackApp(record.getPackageName(), record.getUserId()))
            return false;
        AudioEvidenceSnapshot snapshot = record.getAudioEvidenceSnapshot();
        return snapshot != null && snapshot.active() && snapshot.revision() == expectedRevision
                && AudioPlaybackEvidencePolicy.snapshotFresh(snapshot.snapshotAt(),
                        SystemClock.elapsedRealtime(), SNAPSHOT_FRESH_MS)
                && snapshot.appState() == expectedState && record.getAppState() == expectedState;
    }

    public static boolean isCurrentInactive(AppRecord record,
            nep.timeline.cirno.entity.AppState expectedState, long expectedRevision) {
        AudioEvidenceSnapshot snapshot = record.getAudioEvidenceSnapshot();
        return snapshot != null && !snapshot.active() && !snapshot.hasEvidence()
                && snapshot.revision() == expectedRevision
                && (snapshot.unknownExpired() || !snapshot.snapshotUnknown())
                && AudioPlaybackEvidencePolicy.snapshotFresh(snapshot.snapshotAt(),
                        SystemClock.elapsedRealtime(), SNAPSHOT_FRESH_MS)
                && snapshot.appState() == expectedState && record.getAppState() == expectedState;
    }

    private static void publishSnapshot(AppRecord record, Evidence evidence) {
        record.setAudioEvidenceSnapshot(new AudioEvidenceSnapshot(evidence.active,
                evidence.hasAudioEvidence, evidence.snapshotUnknown, evidence.unknownExpired,
                evidence.candidateSince, evidence.unknownSince, evidence.snapshotAt,
                evidence.revision, evidence.appState));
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
            if (AppConfigs.isBackgroundPlayAllowed(record.getPackageName(), record.getUserId())
                    && !AppConfigs.isBlackApp(record.getPackageName(), record.getUserId())) {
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
            if (event == AudioHandler.PLAYER_STATE_STARTED) {
                boolean newCandidate = evidence.candidateIds.add(interfaceId);
                if (newCandidate && evidence.unknownExpired) {
                    evidence.unknownExpired = false;
                    evidence.unknownSince = 0;
                    evidence.active = false;
                }
                evidence.hasAudioEvidence = true;
                if (newCandidate && evidence.candidateSince == 0)
                    evidence.candidateSince = SystemClock.elapsedRealtime();
            } else if (event == AudioHandler.PLAYER_STATE_PAUSED
                    || event == AudioHandler.PLAYER_STATE_STOPPED
                    || event == AudioHandler.PLAYER_STATE_RELEASED
                    || event == AudioHandler.PLAYER_STATE_IDLE) {
                evidence.candidateIds.remove(interfaceId);
                if (evidence.candidateIds.isEmpty())
                    evidence.candidateSince = 0;
            } else if (event != AudioHandler.PLAYER_UPDATE_DEVICE_ID
                    && event != AudioHandler.PLAYER_UPDATE_PORT_ID) {
                return;
            }
            evidence.revision = ++revision;
            evidence.snapshotAt = 0;
            evidence.snapshotUnknown = true;
            if (!evidence.unknownExpired && evidence.unknownSince == 0
                    && evidence.lastTrustedActive != 0)
                evidence.unknownSince = evidence.lastTrustedActive;
            publishSnapshot(record, evidence);
            enqueueLocked(record);
        }
    }

    /** Called from the freezer worker before audio exemption can take an early return. */
    public static boolean isAudioExempt(AppRecord record) {
        if (record == null)
            return false;
        nep.timeline.cirno.entity.AppState currentState = record.getAppState();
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
            Evidence evidence;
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
                if (!snapshot.trusted) {
                    if (evidence.unknownSince == 0)
                        evidence.unknownSince = now;
                    evidence.snapshotAt = 0;
                    evidence.snapshotUnknown = true;
                } else if (unknown) {
                    if (!evidence.unknownExpired && evidence.unknownSince == 0)
                        evidence.unknownSince = evidence.lastTrustedActive != 0
                                ? evidence.lastTrustedActive : (evidence.candidateSince != 0
                                        ? evidence.candidateSince : now);
                    evidence.snapshotAt = now;
                    evidence.snapshotUnknown = true;
                } else {
                    boolean playerActive = activeIds != null && !activeIds.isEmpty();
                    evidence.active = playerActive || sessionActive;
                    if (evidence.active) {
                        evidence.unknownSince = 0;
                        evidence.unknownExpired = false;
                    }
                    evidence.snapshotAt = now;
                    evidence.snapshotUnknown = false;
                    evidence.lastTrustedActive = evidence.active ? now : 0;
                    if (!evidence.active && (evidence.candidateSince == 0
                            || now - evidence.candidateSince >= START_GRACE_MS)) {
                        evidence.candidateSince = 0;
                        evidence.candidateIds.clear();
                    }
                    evidence.hasAudioEvidence = evidence.active || !evidence.candidateIds.isEmpty();
                }
                publishSnapshot(record, evidence);
            }

            if (snapshot.trusted && !unknown) {
                Set<Integer> ids = activeIds == null ? Collections.emptySet() : activeIds;
                boolean changed;
                boolean shouldThaw;
                boolean audioAllowed = AppConfigs.isBackgroundPlayAllowed(
                        record.getPackageName(), record.getUserId())
                        && !AppConfigs.isBlackApp(record.getPackageName(), record.getUserId());
                synchronized (LOCK) {
                    if (EVIDENCE.get(record) != evidence || evidence.revision != queryRevision
                            || record.getAppState() != evidence.appState)
                        continue;
                    changed = evidence.appState.replaceAudioSnapshot(ids, evidence.active);
                    shouldThaw = (!ids.isEmpty() || sessionActive) && audioAllowed;
                }
                if (shouldThaw) {
                    FreezerHandler.sendAudioThawTask(record, evidence.appState, queryRevision);
                } else if (changed && ids.isEmpty()) {
                    FreezerHandler.sendAudioFreezeTask(record, evidence.appState, queryRevision);
                }
            }

            boolean expiredUnknown = false;
            synchronized (LOCK) {
                Evidence current = EVIDENCE.get(record);
                if (current == evidence && current.revision != queryRevision) {
                    enqueueLocked(record);
                } else if (current == evidence && current.unknownSince != 0
                        && AudioPlaybackEvidencePolicy.unknownExpired(current.unknownSince, now)) {
                    current.active = false;
                    current.hasAudioEvidence = false;
                    current.unknownExpired = true;
                    current.candidateSince = 0;
                    current.candidateIds.clear();
                    current.snapshotAt = now;
                    expiredUnknown = true;
                } else if (current == evidence && current.candidateSince != 0
                        && now - current.candidateSince < START_GRACE_MS) {
                    scheduleRecheck(record, current);
                } else if (current == evidence && current.unknownSince != 0
                        && !AudioPlaybackEvidencePolicy.unknownExpired(current.unknownSince, now)) {
                    scheduleRecheck(record, current);
                } else if (current == evidence && current.active) {
                    scheduleRecheck(record, current);
                }
            }
            if (expiredUnknown) {
                if (record.getAppState() == evidence.appState) {
                    evidence.appState.replaceAudioSnapshot(Collections.emptySet(), false);
                    publishSnapshot(record, evidence);
                    FreezerHandler.sendAudioFreezeTask(record, evidence.appState, queryRevision);
                }
            }
        }
        synchronized (LOCK) {
            if (active && !PENDING.isEmpty() && !queryPosted && !queryInFlight) {
                queryPosted = true;
                Handlers.audioQuery.post(AudioPlaybackEvidence::runQuery);
            }
        }
    }

    private static void timeoutQuery(long serial, List<AppRecord> targets,
            IdentityHashMap<AppRecord, Long> queryRevisions) {
        List<AppRecord> expired = new ArrayList<>();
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
                if (!evidence.unknownExpired && evidence.unknownSince == 0)
                    evidence.unknownSince = evidence.lastTrustedActive != 0
                            ? evidence.lastTrustedActive : (evidence.candidateSince != 0
                                    ? evidence.candidateSince : now);
                evidence.snapshotUnknown = true;
                evidence.snapshotAt = 0;
                if (AudioPlaybackEvidencePolicy.unknownExpired(evidence.unknownSince, now)) {
                    evidence.active = false;
                    evidence.hasAudioEvidence = false;
                    evidence.unknownExpired = true;
                    evidence.candidateSince = 0;
                    evidence.candidateIds.clear();
                    expired.add(record);
                }
                publishSnapshot(record, evidence);
                PENDING.put(record, Boolean.TRUE);
            }
            if (!PENDING.isEmpty() && !queryPosted) {
                queryPosted = true;
                Handlers.audioQuery.post(AudioPlaybackEvidence::runQuery);
            }
        }
        for (AppRecord record : expired) {
            Evidence evidence;
            synchronized (LOCK) {
                evidence = EVIDENCE.get(record);
                if (evidence == null || record.getAppState() != evidence.appState)
                    continue;
                evidence.appState.replaceAudioSnapshot(Collections.emptySet(), false);
                publishSnapshot(record, evidence);
            }
            FreezerHandler.sendAudioFreezeTask(record, evidence.appState, evidence.revision);
        }
    }

    private static void scheduleRecheck(AppRecord record, Evidence evidence) {
        Handlers.audioQuery.postDelayed(() -> {
            synchronized (LOCK) {
                if (active && EVIDENCE.get(record) == evidence)
                    enqueueLocked(record);
            }
        }, RECHECK_MS);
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

    private static final class Evidence {
        private final nep.timeline.cirno.entity.AppState appState;
        private final Set<Integer> candidateIds = new HashSet<>();
        private boolean active;
        private boolean hasAudioEvidence;
        private long candidateSince;
        private long lastTrustedActive;
        private long snapshotAt;
        private long unknownSince;
        private long revision;
        private boolean snapshotUnknown;
        private boolean unknownExpired;

        private Evidence(nep.timeline.cirno.entity.AppState appState) {
            this.appState = appState;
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
