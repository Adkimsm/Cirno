package io.github.adkimsm.cirno.entity;

/** A published exemption is tied to one runtime and one AppState, never restored as a boolean. */
public record LocationEvidenceSnapshot(AppState appState, long epoch, long revision,
        boolean active, long expiresAt) {
    public static LocationEvidenceSnapshot inactive() {
        return new LocationEvidenceSnapshot(null, -1, 0, false, 0);
    }

    public boolean matches(AppState state, long currentEpoch, long now) {
        return appState == state && epoch == currentEpoch && active && now < expiresAt;
    }
}
