package nep.timeline.cirno.entity;

import nep.timeline.cirno.services.AudioPlaybackEvidencePolicy;

/** Immutable audio facts published for the freezer's lock-free final exemption check. */
public record AudioEvidenceSnapshot(boolean active, boolean hasEvidence,
        boolean snapshotUnknown, boolean unknownExpired, long candidateSince,
        long unknownSince, long snapshotAt, long revision, AppState appState) {
    public boolean retainsExemption(long now, long snapshotFreshMs) {
        if (AudioPlaybackEvidencePolicy.snapshotFresh(snapshotAt, now, snapshotFreshMs)) {
            if (active)
                return true;
            if (!snapshotUnknown)
                return AudioPlaybackEvidencePolicy.retainExemption(false, candidateSince, 0, now);
        }
        if (unknownExpired || !hasEvidence)
            return false;
        long unknownAnchor = unknownSince != 0 ? unknownSince : (active ? snapshotAt : 0);
        if (AudioPlaybackEvidencePolicy.unknownExpired(unknownAnchor, now))
            return false;
        return AudioPlaybackEvidencePolicy.retainExemption(false, candidateSince,
                unknownAnchor, now);
    }

    public static AudioEvidenceSnapshot inactive() {
        return new AudioEvidenceSnapshot(false, false, false, false, 0, 0, 0, 0, null);
    }
}
