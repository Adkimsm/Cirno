package nep.timeline.cirno.entity;

import org.junit.Test;

import java.util.Set;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class AppStateAudioSnapshotTest {
    @Test
    public void snapshotReplacesRatherThanAccumulatesPlayerIds() {
        AppState state = new AppState();
        assertTrue(state.replaceAudioInterfaces(Set.of(1, 2)));
        assertTrue(state.isAudio());
        assertTrue(state.replaceAudioInterfaces(Set.of(2)));
        assertTrue(state.isAudio());
        assertFalse(state.replaceAudioInterfaces(Set.of(2)));
        assertTrue(state.replaceAudioInterfaces(Set.of()));
        assertFalse(state.isAudio());
    }
}
