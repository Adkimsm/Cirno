package io.github.adkimsm.cirno.entity;

import io.github.adkimsm.cirno.services.AudioPlaybackEvidencePolicy;

/** Immutable audio facts published for the freezer's lock-free final exemption check. */
public record AudioEvidenceSnapshot(boolean active, boolean hasEvidence,
        boolean snapshotUnknown, boolean unknownExpired, boolean deferActive,
        boolean deferUsed, long candidateSince, long unknownSince, long snapshotAt,
        long revision, AppState appState) {
    public boolean retainsExemption(long now, long snapshotFreshMs) {
        if (unknownExpired)
            return false;
        if (unknownSince != 0 && AudioPlaybackEvidencePolicy.unknownExpired(unknownSince, now))
            return false;
        if (!snapshotUnknown && AudioPlaybackEvidencePolicy.snapshotFresh(snapshotAt, now,
                snapshotFreshMs)) {
            if (active)
                return true;
            return AudioPlaybackEvidencePolicy.retainExemption(false, candidateSince, 0, now);
        }
        if (!hasEvidence)
            return false;
        long unknownAnchor = unknownSince != 0 ? unknownSince : (active ? snapshotAt : 0);
        return AudioPlaybackEvidencePolicy.retainExemption(false, candidateSince,
                unknownAnchor, now);
    }

    public static AudioEvidenceSnapshot inactive() {
        return new AudioEvidenceSnapshot(false, false, false, false, false, false,
                0, 0, 0, 0, null);
    }
}
