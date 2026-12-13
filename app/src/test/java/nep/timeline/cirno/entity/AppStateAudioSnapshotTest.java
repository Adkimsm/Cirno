package nep.timeline.cirno.entity;

import org.junit.Test;

import java.util.Set;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class AppStateAudioSnapshotTest {
    @Test
    public void snapshotReplacesRatherThanAccumulatesPlayerIds() {
        AppState state = new AppState();
        assertTrue(state.replaceAudioSnapshot(Set.of(1, 2), true));
        assertTrue(state.isAudio());
        assertTrue(state.replaceAudioSnapshot(Set.of(2), true));
        assertTrue(state.isAudio());
        assertFalse(state.replaceAudioSnapshot(Set.of(2), true));
        assertTrue(state.replaceAudioSnapshot(Set.of(), false));
        assertFalse(state.isAudio());
    }

    @Test
    public void sessionCanStartAndStopWithoutPlayerIds() {
        AppState state = new AppState();
        assertTrue(state.replaceAudioSnapshot(Set.of(), true));
        assertTrue(state.isAudio());
        assertFalse(state.replaceAudioSnapshot(Set.of(), true));
        assertTrue(state.replaceAudioSnapshot(Set.of(), false));
        assertFalse(state.isAudio());
    }
}
