package io.github.adkimsm.cirno.hooks.android.audio;

import android.content.pm.ApplicationInfo;
import android.view.KeyEvent;

import org.junit.Test;

import static org.junit.Assert.*;

public class BluetoothMediaSourceTest {
    private static HardwareMediaKeys.Event event(int id, int action, long time) {
        return new HardwareMediaKeys.Event(id, -1, KeyEvent.KEYCODE_MEDIA_PLAY, action, 0, time, time);
    }

    @Test public void packageUidSystemInstallationAndEnabledStateMustAllMatch() {
        int uid = 1002;
        assertTrue(BluetoothMediaSource.matchesApp("com.android.bluetooth", uid, ApplicationInfo.FLAG_SYSTEM, true, uid));
        assertTrue(BluetoothMediaSource.matchesApp("com.android.bluetooth", uid, ApplicationInfo.FLAG_UPDATED_SYSTEM_APP, true, uid));
        assertFalse(BluetoothMediaSource.matchesApp("com.android.bluetooth", 10001, ApplicationInfo.FLAG_SYSTEM, true, uid));
        assertFalse(BluetoothMediaSource.matchesApp("com.android.bluetooth", uid, 0, true, uid));
        assertFalse(BluetoothMediaSource.matchesApp("fake.bluetooth", uid, ApplicationInfo.FLAG_SYSTEM, true, uid));
        assertFalse(BluetoothMediaSource.matchesApp("com.android.bluetooth", uid, ApplicationInfo.FLAG_SYSTEM, false, uid));
    }

    @Test public void bluetoothEventsRequireTheirCapturedOriginAndDoNotBorrowSystemInputEvidence() {
        var keys = new HardwareMediaKeys();
        Object caller = new String("process"), replacement = new String("process");
        var down = event(1, KeyEvent.ACTION_DOWN, 90);
        keys.observeBluetooth(down, caller, 1, 100);
        assertSame(caller, keys.bluetoothOrigin(down, 1, 100));
        assertFalse(keys.take(down, 1, 100, android.os.Process.SYSTEM_UID, 42, 42));
        assertFalse(keys.takeBluetooth(down, replacement, 1, 100));
        assertTrue(keys.takeBluetooth(down, caller, 1, 100));
        assertNull(keys.bluetoothOrigin(down, 1, 100));
        assertFalse(keys.takeBluetooth(down, caller, 1, 100));
    }

    @Test public void separateAvrcpDownTimesStillRequireOrderedDownUpForSameOrigin() {
        var keys = new HardwareMediaKeys();
        Object caller = new Object(), other = new Object();
        var down = event(1, KeyEvent.ACTION_DOWN, 90);
        var early = event(2, KeyEvent.ACTION_UP, 91);
        var up = event(3, KeyEvent.ACTION_UP, 95);
        keys.observeBluetooth(early, caller, 1, 100);
        assertFalse(keys.takeBluetooth(early, caller, 1, 100));
        keys.observeBluetooth(down, caller, 1, 100);
        assertTrue(keys.takeBluetooth(down, caller, 1, 100));
        keys.observeBluetooth(up, other, 1, 100);
        assertFalse(keys.takeBluetooth(up, other, 1, 100));
        var valid = event(4, KeyEvent.ACTION_UP, 96);
        keys.observeBluetooth(valid, caller, 1, 100);
        assertTrue(keys.takeBluetooth(valid, caller, 1, 100));
        var replay = event(5, KeyEvent.ACTION_UP, 97);
        keys.observeBluetooth(replay, caller, 1, 100);
        assertFalse(keys.takeBluetooth(replay, caller, 1, 100));
    }

    @Test public void changedEventsExpiryAndReloadCannotUseCapturedBluetoothEvidence() {
        var keys = new HardwareMediaKeys();
        Object caller = new Object();
        var down = event(1, KeyEvent.ACTION_DOWN, 90);
        keys.observeBluetooth(down, caller, 1, 100);
        assertNull(keys.bluetoothOrigin(event(1, KeyEvent.ACTION_UP, 90), 1, 100));
        assertFalse(keys.takeBluetooth(down, caller, 2, 100));
        keys.observeBluetooth(down, caller, 2, 100);
        assertFalse(keys.takeBluetooth(down, caller, 2, 5090));
    }

    @Test public void bluetoothAndPhysicalInputShareOneBoundedTableWithoutEviction() {
        var keys = new HardwareMediaKeys();
        Object caller = new Object();
        for (int id = 1; id <= 128; id++) keys.observeBluetooth(event(id, KeyEvent.ACTION_DOWN, 90), caller, 1, 100);
        var overflow = event(129, KeyEvent.ACTION_DOWN, 90);
        keys.observeBluetooth(overflow, caller, 1, 100);
        assertNull(keys.bluetoothOrigin(overflow, 1, 100));
        var physical = new HardwareMediaKeys.Event(130, 4, KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.ACTION_DOWN, 0, 90, 90);
        keys.observe(physical, 1, 100);
        keys.arm(physical, 1, 100);
        assertFalse(keys.take(physical, 1, 100, android.os.Process.SYSTEM_UID, 42, 42));
        assertSame(caller, keys.bluetoothOrigin(event(1, KeyEvent.ACTION_DOWN, 90), 1, 100));
        keys.clear();
        keys.observe(physical, 2, 100);
        keys.arm(physical, 2, 100);
        assertTrue(keys.take(physical, 2, 100, android.os.Process.SYSTEM_UID, 42, 42));
    }

    @Test public void duplicateDownCannotCreateAnExtraPairAndOriginReplacementDoesNotInheritDown() {
        var keys = new HardwareMediaKeys();
        Object caller = new Object(), newProcess = new Object();
        var first = event(1, KeyEvent.ACTION_DOWN, 90);
        var duplicate = event(2, KeyEvent.ACTION_DOWN, 91);
        keys.observeBluetooth(first, caller, 1, 100);
        keys.observeBluetooth(duplicate, caller, 1, 100);
        assertTrue(keys.takeBluetooth(first, caller, 1, 100));
        assertFalse(keys.takeBluetooth(duplicate, caller, 1, 100));
        var wrongUp = event(3, KeyEvent.ACTION_UP, 95);
        keys.observeBluetooth(wrongUp, newProcess, 1, 100);
        assertFalse(keys.takeBluetooth(wrongUp, newProcess, 1, 100));
        var up = event(4, KeyEvent.ACTION_UP, 96);
        keys.observeBluetooth(up, caller, 1, 100);
        assertTrue(keys.takeBluetooth(up, caller, 1, 100));
        var replay = event(5, KeyEvent.ACTION_UP, 97);
        keys.observeBluetooth(replay, caller, 1, 100);
        assertFalse(keys.takeBluetooth(replay, caller, 1, 100));
    }

    @Test public void repeatsAreOrderedWithinOneAuthenticatedBluetoothPress() {
        var keys = new HardwareMediaKeys();
        Object caller = new Object();
        var down = event(1, KeyEvent.ACTION_DOWN, 90);
        keys.observeBluetooth(down, caller, 1, 100);
        assertTrue(keys.takeBluetooth(down, caller, 1, 100));
        var repeat = new HardwareMediaKeys.Event(2, -1, KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.ACTION_DOWN, 1, 95, 95);
        keys.observeBluetooth(repeat, caller, 1, 100);
        assertTrue(keys.takeBluetooth(repeat, caller, 1, 100));
        var duplicate = new HardwareMediaKeys.Event(3, -1, KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.ACTION_DOWN, 1, 96, 96);
        keys.observeBluetooth(duplicate, caller, 1, 100);
        assertFalse(keys.takeBluetooth(duplicate, caller, 1, 100));
        var up = event(4, KeyEvent.ACTION_UP, 97);
        keys.observeBluetooth(up, caller, 1, 100);
        assertTrue(keys.takeBluetooth(up, caller, 1, 100));
        var late = new HardwareMediaKeys.Event(5, -1, KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.ACTION_DOWN, 2, 98, 98);
        keys.observeBluetooth(late, caller, 1, 100);
        assertFalse(keys.takeBluetooth(late, caller, 1, 100));
    }
}
