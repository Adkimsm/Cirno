package io.github.adkimsm.cirno.hooks.android.audio;

import android.os.Process;
import android.view.KeyEvent;

import org.junit.Test;

import static org.junit.Assert.*;

public class HardwareMediaKeysTest {
    private final HardwareMediaKeys keys = new HardwareMediaKeys();
    private static final int PID = 83;

    private static HardwareMediaKeys.Event event(int id, int action, long time) {
        return new HardwareMediaKeys.Event(id, 7, KeyEvent.KEYCODE_MEDIA_PLAY, action, 0, 90, time);
    }

    @Test public void onlyActualSystemServerDispatchCanConsumeArmedHardwareEvent() {
        var down = event(1, KeyEvent.ACTION_DOWN, 90);
        keys.observe(down, 1, 100);
        assertFalse(keys.take(down, 1, 100, Process.SYSTEM_UID, PID, PID));
        keys.arm(down, 1, 100);
        assertFalse(keys.take(down, 1, 100, 10001, PID, PID));
        assertFalse(keys.take(down, 1, 100, Process.SYSTEM_UID, PID + 1, PID));
        assertTrue(keys.take(down, 1, 100, Process.SYSTEM_UID, PID, PID));
        keys.observe(down, 1, 100);
        keys.arm(down, 1, 100);
        assertFalse(keys.take(down, 1, 100, Process.SYSTEM_UID, PID, PID));
    }

    @Test public void staleOrModifiedEventsCannotRearmOrClaim() {
        var down = event(1, KeyEvent.ACTION_DOWN, 90);
        var altered = event(1, KeyEvent.ACTION_UP, 100);
        keys.observe(down, 1, 100);
        keys.arm(altered, 1, 100);
        assertFalse(keys.take(down, 1, 100, Process.SYSTEM_UID, PID, PID));
        keys.arm(down, 1, 100);
        assertFalse(keys.take(down, 1, 5090, Process.SYSTEM_UID, PID, PID));
        keys.observe(down, 1, 100);
        keys.arm(down, 1, 100);
        assertFalse(keys.take(down, 2, 100, Process.SYSTEM_UID, PID, PID));
    }

    @Test public void capacityDoesNotEvictExistingEvents() {
        for (int i = 1; i <= 129; i++) keys.observe(event(i, KeyEvent.ACTION_DOWN, 90), 1, 100);
        var overflow = event(129, KeyEvent.ACTION_DOWN, 90);
        keys.arm(overflow, 1, 100);
        assertFalse(keys.take(overflow, 1, 100, Process.SYSTEM_UID, PID, PID));
        var first = event(1, KeyEvent.ACTION_DOWN, 90);
        keys.arm(first, 1, 100);
        assertTrue(keys.take(first, 1, 100, Process.SYSTEM_UID, PID, PID));
    }

    @Test public void upRequiresAnAlreadyDispatchedDownAndOnlyPairsOnce() {
        var down = event(1, KeyEvent.ACTION_DOWN, 90);
        var earlyUp = event(2, KeyEvent.ACTION_UP, 92);
        var up = event(3, KeyEvent.ACTION_UP, 95);
        var extraUp = event(4, KeyEvent.ACTION_UP, 96);
        for (var key : new HardwareMediaKeys.Event[]{down, earlyUp, up, extraUp}) {
            keys.observe(key, 1, 100);
            keys.arm(key, 1, 100);
        }
        assertFalse(keys.take(earlyUp, 1, 100, Process.SYSTEM_UID, PID, PID));
        assertTrue(keys.take(down, 1, 100, Process.SYSTEM_UID, PID, PID));
        assertFalse(keys.take(earlyUp, 1, 100, Process.SYSTEM_UID, PID, PID));
        assertTrue(keys.take(up, 1, 100, Process.SYSTEM_UID, PID, PID));
        assertFalse(keys.take(extraUp, 1, 100, Process.SYSTEM_UID, PID, PID));
    }

    @Test public void policyRepeatNeedsTheOriginalDownAndCannotReplayAfterUp() {
        var down = event(1, KeyEvent.ACTION_DOWN, 90);
        var repeat = new HardwareMediaKeys.Event(2, 7, KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.ACTION_DOWN, 1, 90, 95);
        keys.armRepeat(down, repeat, 1, 100);
        assertFalse(keys.take(repeat, 1, 100, Process.SYSTEM_UID, PID, PID));
        keys.observe(down, 1, 100);
        keys.arm(down, 1, 100);
        assertTrue(keys.take(down, 1, 100, Process.SYSTEM_UID, PID, PID));
        keys.armRepeat(down, repeat, 1, 100);
        assertTrue(keys.take(repeat, 1, 100, Process.SYSTEM_UID, PID, PID));
        assertFalse(keys.take(repeat, 1, 100, Process.SYSTEM_UID, PID, PID));
        var duplicate = new HardwareMediaKeys.Event(3, 7, KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.ACTION_DOWN, 1, 90, 96);
        keys.armRepeat(down, duplicate, 1, 100);
        assertFalse(keys.take(duplicate, 1, 100, Process.SYSTEM_UID, PID, PID));
        var up = event(4, KeyEvent.ACTION_UP, 97);
        keys.observe(up, 1, 100);
        keys.arm(up, 1, 100);
        assertTrue(keys.take(up, 1, 100, Process.SYSTEM_UID, PID, PID));
        var late = new HardwareMediaKeys.Event(5, 7, KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.ACTION_DOWN, 2, 90, 98);
        keys.armRepeat(down, late, 1, 100);
        assertFalse(keys.take(late, 1, 100, Process.SYSTEM_UID, PID, PID));
    }

    @Test public void repeatCannotStartSequenceOrOutliveOriginalEvidence() {
        var orphan = new HardwareMediaKeys.Event(1, 7, KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.ACTION_DOWN, 1, 90, 95);
        keys.observe(orphan, 1, 100);
        keys.arm(orphan, 1, 100);
        assertFalse(keys.take(orphan, 1, 100, Process.SYSTEM_UID, PID, PID));
        var down = event(2, KeyEvent.ACTION_DOWN, 90);
        keys.observe(down, 1, 100);
        keys.arm(down, 1, 100);
        assertTrue(keys.take(down, 1, 100, Process.SYSTEM_UID, PID, PID));
        var late = new HardwareMediaKeys.Event(3, 7, KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.ACTION_DOWN, 2, 90, 5091);
        keys.armRepeat(down, late, 1, 5091);
        assertFalse(keys.take(late, 1, 5091, Process.SYSTEM_UID, PID, PID));
    }

    @Test public void handlerAuthenticationAndFinalDispatchAreEachOneShot() {
        var down = event(1, KeyEvent.ACTION_DOWN, 90);
        keys.observe(down, 1, 100);
        keys.arm(down, 1, 100);
        assertFalse(keys.takeDispatch(down, null, 1, 100));
        assertTrue(keys.take(down, 1, 100, Process.SYSTEM_UID, PID, PID));
        assertTrue(keys.takeDispatch(down, null, 1, 100));
        assertFalse(keys.takeDispatch(down, null, 1, 100));
        assertFalse(keys.take(down, 1, 100, Process.SYSTEM_UID, PID, PID));
    }

    @Test public void onlyPairedAuthenticUpCanBecomeAPlatformTapTransformation() {
        var down = event(1, KeyEvent.ACTION_DOWN, 90);
        var up = event(2, KeyEvent.ACTION_UP, 95);
        for (var key : new HardwareMediaKeys.Event[]{down, up}) {
            keys.observe(key, 1, 100);
            keys.arm(key, 1, 100);
        }
        assertFalse(keys.takeTransformation(up, null, 1, 100));
        assertTrue(keys.take(down, 1, 100, Process.SYSTEM_UID, PID, PID));
        assertTrue(keys.take(up, 1, 100, Process.SYSTEM_UID, PID, PID));
        assertTrue(keys.takeTransformation(up, null, 1, 100));
        assertFalse(keys.takeTransformation(up, null, 1, 100));
        assertFalse(keys.takeDispatch(up, null, 1, 100));
        assertFalse(keys.takeDispatch(down, null, 1, 100));
        var outOfOrder = event(3, KeyEvent.ACTION_UP, 96);
        keys.observe(outOfOrder, 1, 100);
        keys.arm(outOfOrder, 1, 100);
        assertFalse(keys.take(outOfOrder, 1, 100, Process.SYSTEM_UID, PID, PID));
        assertFalse(keys.takeTransformation(outOfOrder, null, 1, 100));
    }

    @Test public void aDeliveredPressCannotBeReauthorizedThroughTapConversion() {
        var down = event(1, KeyEvent.ACTION_DOWN, 90);
        var up = event(2, KeyEvent.ACTION_UP, 95);
        for (var key : new HardwareMediaKeys.Event[]{down, up}) {
            keys.observe(key, 1, 100);
            keys.arm(key, 1, 100);
        }
        assertTrue(keys.take(down, 1, 100, Process.SYSTEM_UID, PID, PID));
        assertTrue(keys.takeDispatch(down, null, 1, 100));
        assertTrue(keys.take(up, 1, 100, Process.SYSTEM_UID, PID, PID));
        assertFalse(keys.takeTransformation(up, null, 1, 100));
        assertTrue(keys.takeDispatch(up, null, 1, 100));
        assertFalse(keys.takeTransformation(up, null, 1, 100));
    }

    @Test public void trustedBuiltInDeviceZeroIsValidButVirtualDeviceCannotUsePhysicalEvidence() {
        var builtIn = new HardwareMediaKeys.Event(1, 0, KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.ACTION_DOWN, 0, 90, 90);
        keys.observe(builtIn, 1, 100);
        keys.arm(builtIn, 1, 100);
        assertTrue(keys.take(builtIn, 1, 100, Process.SYSTEM_UID, PID, PID));
        var virtual = new HardwareMediaKeys.Event(2, -1, KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.ACTION_DOWN, 0, 90, 90);
        keys.observe(virtual, 1, 100);
        keys.arm(virtual, 1, 100);
        assertFalse(keys.take(virtual, 1, 100, Process.SYSTEM_UID, PID, PID));
    }
}
