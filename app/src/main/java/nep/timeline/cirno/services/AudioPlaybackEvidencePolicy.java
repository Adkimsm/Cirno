package nep.timeline.cirno.services;

import java.util.Map;
import java.util.Set;

/** Pure rules shared by audio evidence checks and tests. */
public final class AudioPlaybackEvidencePolicy {
    public static final long START_GRACE_MS = 2_000L;
    public static final long UNKNOWN_MAX_MS = 30_000L;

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

    static boolean isRestoreCandidate(int uid, int userId, String packageName,
            boolean alreadyTracked, boolean pendingStop, Set<Integer> activePlayerUids,
            Map<Integer, Set<String>> activeSessionPackages) {
        return alreadyTracked || pendingStop || activePlayerUids.contains(uid)
                || (packageName != null && activeSessionPackages
                        .getOrDefault(userId, Set.of()).contains(packageName));
    }
}
