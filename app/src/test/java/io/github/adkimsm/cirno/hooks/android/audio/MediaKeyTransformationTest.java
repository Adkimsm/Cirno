package io.github.adkimsm.cirno.hooks.android.audio;

import android.view.KeyEvent;
import org.junit.Test;
import static org.junit.Assert.*;

public class MediaKeyTransformationTest {
    private final HardwareMediaKeys.Event up = event(1, KeyEvent.ACTION_UP, 95);

    private static HardwareMediaKeys.Event event(int id, int action, long time) {
        return new HardwareMediaKeys.Event(id, 7, KeyEvent.KEYCODE_HEADSETHOOK, action, 0, 90, time);
    }

    @Test public void platformTapRequiresExactlyOneDownThenOneUpOfTheOriginalEvent() {
        var transform = new SendMediaButtonHook.Transform(up, 1000, 42, 1);
        assertTrue(transform.take(event(2, KeyEvent.ACTION_DOWN, 95), 1000, 42, 1));
        assertTrue(transform.take(up, 1000, 42, 1));
        assertFalse(transform.take(up, 1000, 42, 1));
        assertFalse(transform.take(event(3, KeyEvent.ACTION_DOWN, 95), 1000, 42, 1));
    }

    @Test public void changedIdentityEpochOrderingOrKeyEndsTheTransformation() {
        for (int branch = 0; branch < 6; branch++) {
            var transform = new SendMediaButtonHook.Transform(up, 1000, 42, 1);
            var key = branch == 3 ? up : branch == 4 ? event(2, KeyEvent.ACTION_DOWN, 96)
                    : branch == 5 ? new HardwareMediaKeys.Event(2, 8, KeyEvent.KEYCODE_HEADSETHOOK, KeyEvent.ACTION_DOWN, 0, 90, 95)
                    : event(2, KeyEvent.ACTION_DOWN, 95);
            assertFalse(transform.take(key, branch == 0 ? 10001 : 1000, branch == 1 ? 43 : 42, branch == 2 ? 2 : 1));
            assertFalse(transform.take(event(2, KeyEvent.ACTION_DOWN, 95), 1000, 42, 1));
        }
    }
}
