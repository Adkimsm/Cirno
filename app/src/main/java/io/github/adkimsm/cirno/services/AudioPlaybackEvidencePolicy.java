package io.github.adkimsm.cirno.services;

import java.util.Map;
import java.util.Set;

/** Pure rules shared by audio evidence checks and tests. */
public final class AudioPlaybackEvidencePolicy {
    public static final long START_GRACE_MS = 2_000L;
    public static final long UNKNOWN_MAX_MS = 30_000L;
    public static final long SNAPSHOT_FRESH_MS = 750L;
    public static final long QUERY_MAX_MS = 1_500L;
    public static final long DEFER_BUDGET_MS = 1_500L;
    public static final long RECHECK_MS = 250L;
    public static final long AUDIO_FREEZE_RETRY_MS = 250L;

    public enum Decision { ACTIVE, INACTIVE, UNKNOWN }

    private AudioPlaybackEvidencePolicy() {
    }

    public static boolean retainExemption(boolean active, long candidateSince,
            long unknownSince, long now) {
        return active
                || (candidateSince != 0 && now >= candidateSince
                        && now - candidateSince <= START_GRACE_MS)
                || (unknownSince != 0 && now >= unknownSince
                        && now - unknownSince < UNKNOWN_MAX_MS);
    }

    public static boolean unknownExpired(long unknownSince, long now) {
        return unknownSince != 0 && now >= unknownSince
                && now - unknownSince >= UNKNOWN_MAX_MS;
    }

    public static boolean snapshotFresh(long snapshotAt, long now, long maxAge) {
        return snapshotAt != 0 && now >= snapshotAt && now - snapshotAt <= maxAge;
    }

    public static boolean shouldWaitForMediaSession(boolean playerActive,
            boolean sessionSnapshotAvailable, boolean matchingSessionPlaying) {
        return !playerActive && !sessionSnapshotAvailable && !matchingSessionPlaying;
    }

    /**
     * Ordered evidence merge: attribution first, then positive sources, then completeness.
     * Attribution failure is never overridden by another source.
     */
    public static Decision decide(boolean attributionTrusted, boolean playerActive,
            boolean playerRouteUnknown, boolean sessionPlaying, boolean sessionTransitioning,
            boolean sessionComplete, boolean snapshotTrusted) {
        if (!attributionTrusted || !snapshotTrusted)
            return Decision.UNKNOWN;
        if (playerActive || sessionPlaying)
            return Decision.ACTIVE;
        if (playerRouteUnknown || sessionTransitioning || !sessionComplete)
            return Decision.UNKNOWN;
        return Decision.INACTIVE;
    }

    /**
     * Stable, fully covered playback may skip the self-renewing recheck only when the source
     * coverage has been proven. Production keeps the bounded recheck until then.
     */
    public static boolean needsRecheck(boolean stableSourceProven, boolean active,
            boolean snapshotUnknown, long candidateSince, long unknownSince, boolean unknownExpired) {
        if (unknownExpired)
            return false;
        if (stableSourceProven && active && !snapshotUnknown && candidateSince == 0
                && unknownSince == 0)
            return false;
        return active || candidateSince != 0 || unknownSince != 0;
    }

    /**
     * Freeze deferral is only allowed for a stable source whose last trusted conclusion was
     * ACTIVE and only became stale due to long inactivity, with an unused budget.
     */
    public static boolean deferEligible(boolean stableSourceProven, boolean sameInstance,
            boolean configAllowed, boolean tracked, boolean lastTrustedActive,
            boolean snapshotUnknown, boolean unknownExpired, boolean budgetUsed) {
        return stableSourceProven && sameInstance && configAllowed && tracked
                && lastTrustedActive && !snapshotUnknown && !unknownExpired && !budgetUsed;
    }

    public static boolean deferDeadlineReached(long deadlineElapsed, long nowElapsed) {
        return deadlineElapsed > 0 && nowElapsed >= deadlineElapsed;
    }

    public static boolean stopDeadlineReached(long deadlineUptime, long nowUptime) {
        return deadlineUptime > 0 && nowUptime >= deadlineUptime;
    }

    public static boolean needsConflictProbe(boolean background, boolean attributable,
            boolean allMusicPlayers, boolean conflictingOrReviewRequired) {
        return background && attributable && allMusicPlayers && conflictingOrReviewRequired;
    }

    /** Only an explicit media/music attribute pair may be treated as confirmable music. */
    public static boolean isConfirmableMusicUsage(int usage, int contentType) {
        return usage == android.media.AudioAttributes.USAGE_MEDIA
                && contentType == android.media.AudioAttributes.CONTENT_TYPE_MUSIC;
    }

    public static long stopRemainingMs(long deadlineUptime, long nowUptime,
            long configuredDelayMs) {
        if (deadlineUptime > 0)
            return Math.max(0L, deadlineUptime - nowUptime);
        return Math.max(0L, configuredDelayMs);
    }

    /** Local false is required before the remote call; two false values are still one weak signal. */
    public static boolean shouldReadRemoteMusic(boolean localMusicActive) {
        return !localMusicActive;
    }

    /** A weak music probe can trigger one merged review but never directly grants exemption. */
    public static boolean weakProbeRequiresReview(boolean localActive, boolean remoteActive) {
        return localActive || remoteActive;
    }

    static boolean isRestoreCandidate(int uid, int userId, String packageName,
            boolean alreadyTracked, boolean pendingStop, Set<Integer> activePlayerUids,
            Map<Integer, Set<String>> activeSessionPackages) {
        return alreadyTracked || pendingStop || activePlayerUids.contains(uid)
                || (packageName != null && activeSessionPackages
                        .getOrDefault(userId, Set.of()).contains(packageName));
    }
}
