package io.github.adkimsm.cirno.services;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class AudioPlaybackDiagnosticsTest {
    @Test
    public void countersAreAggregateAndResettableWhenEnabled() {
        AudioPlaybackDiagnostics.setTestEnabled(true);
        try {
            AudioPlaybackDiagnostics.reset();
            AudioPlaybackDiagnostics.count(AudioPlaybackDiagnostics.Counter.EVENT_PLAYER);
            AudioPlaybackDiagnostics.add(AudioPlaybackDiagnostics.Counter.QUERY_TARGET, 3);
            assertEquals(1, AudioPlaybackDiagnostics.get(
                    AudioPlaybackDiagnostics.Counter.EVENT_PLAYER));
            assertEquals(3, AudioPlaybackDiagnostics.get(
                    AudioPlaybackDiagnostics.Counter.QUERY_TARGET));
            assertTrue(AudioPlaybackDiagnostics.enabled());
            AudioPlaybackDiagnostics.reset();
            assertEquals(0, AudioPlaybackDiagnostics.snapshot().size());
        } finally {
            AudioPlaybackDiagnostics.setTestEnabled(false);
        }
    }
}
