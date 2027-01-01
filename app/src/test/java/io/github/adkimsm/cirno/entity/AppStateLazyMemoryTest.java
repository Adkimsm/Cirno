package io.github.adkimsm.cirno.entity;

import android.os.IBinder;
import android.os.IInterface;
import android.os.Parcel;

import org.junit.Test;

import java.io.FileDescriptor;
import java.lang.reflect.Field;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class AppStateLazyMemoryTest {
    private static final String[] SET_FIELDS = {
            "activities",
            "locationListeners",
            "interfaceIds",
            "recordingIds",
            "cameraIds",
            "windowTokens",
            "appVisibleWindowTokens",
            "appOpVisibleWindowTokens"
    };

    private static Object fieldValue(AppState state, String name) throws Exception {
        Field field = AppState.class.getDeclaredField(name);
        field.setAccessible(true);
        return field.get(state);
    }

    @Test
    public void freshAppStateAllocatesNoInternalSets() throws Exception {
        AppState state = new AppState();
        for (String name : SET_FIELDS) {
            assertNull("Expected lazy null set for " + name, fieldValue(state, name));
        }
        Map<String, Object> saved = state.saveState();
        AppState restored = new AppState();
        restored.restoreState(saved);
        for (String name : SET_FIELDS) {
            assertNull("Expected null set after empty restore for " + name, fieldValue(restored, name));
        }
    }

    @Test
    public void setsAllocateOnUseAndReclaimWhenEmpty() throws Exception {
        AppState state = new AppState();
        IBinder token = new StubBinder();

        assertTrue(state.addActivity(null));
        assertNotNull(fieldValue(state, "activities"));
        assertTrue(state.isVisible());
        assertTrue(state.removeActivity(null));
        assertNull(fieldValue(state, "activities"));
        assertFalse(state.isVisible());

        state.replaceLocationSnapshot(Set.of(token), true);
        assertNotNull(fieldValue(state, "locationListeners"));
        assertTrue(state.isLocation());
        state.replaceLocationSnapshot(Set.of(), false);
        assertNull(fieldValue(state, "locationListeners"));
        assertFalse(state.isLocation());

        assertTrue(state.replaceAudioSnapshot(Set.of(1), true));
        assertNotNull(fieldValue(state, "interfaceIds"));
        assertTrue(state.replaceAudioSnapshot(Set.of(), false));
        assertNull(fieldValue(state, "interfaceIds"));

        state.replaceRecordingSnapshot(Set.of(7), true);
        assertNotNull(fieldValue(state, "recordingIds"));
        state.replaceRecordingSnapshot(Set.of(), false);
        assertNull(fieldValue(state, "recordingIds"));

        assertTrue(state.addCameraId("0"));
        assertNotNull(fieldValue(state, "cameraIds"));
        assertTrue(state.removeCameraId("0"));
        assertNull(fieldValue(state, "cameraIds"));

        assertTrue(state.addWindowToken(token, true, true));
        assertTrue(state.isOverlay());
        assertTrue(state.setWindowAppVisibility(token, false));
        assertNull(fieldValue(state, "appVisibleWindowTokens"));
        assertFalse(state.isOverlay());
        assertFalse(state.removeWindowToken(token));
        assertNull(fieldValue(state, "windowTokens"));
        assertNull(fieldValue(state, "appOpVisibleWindowTokens"));
    }

    private static final class StubBinder implements IBinder {
        @Override public String getInterfaceDescriptor() { return null; }
        @Override public boolean pingBinder() { return true; }
        @Override public boolean isBinderAlive() { return true; }
        @Override public IInterface queryLocalInterface(String descriptor) { return null; }
        @Override public void dump(FileDescriptor fd, String[] args) {}
        @Override public void dumpAsync(FileDescriptor fd, String[] args) {}
        @Override public boolean transact(int code, Parcel data, Parcel reply, int flags) { return false; }
        @Override public void linkToDeath(DeathRecipient recipient, int flags) {}
        @Override public boolean unlinkToDeath(DeathRecipient recipient, int flags) { return true; }
    }
}
