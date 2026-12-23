package io.github.adkimsm.cirno.entity;

/** Self-expiring even when the shared audio query worker is blocked. */
public record RecordingEvidenceSnapshot(AppState appState, long epoch, long revision,
        long expiresAt) {
    public static RecordingEvidenceSnapshot inactive() {
        return new RecordingEvidenceSnapshot(null, -1, 0, 0);
    }

    public boolean matches(AppState state, long currentEpoch, long time) {
        return appState == state && epoch == currentEpoch && expiresAt > time;
    }
}
