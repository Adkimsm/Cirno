package io.github.adkimsm.cirno.services;

import android.media.AudioRecordingConfiguration;
import android.os.IBinder;
import org.junit.Test;
import java.util.List;
import static org.junit.Assert.*;

public class RecordingAdapterTest {
    static class Contract {
        public int trackRecorder(IBinder token) { return 1; }
        public void recorderEvent(int id, int event) {}
        public void releaseRecorder(int id) {}
        public List<AudioRecordingConfiguration> updateSnapshot(int event, int id,
                AudioRecordingConfiguration config) { return null; }
        public void dispatchCallbacks(List<AudioRecordingConfiguration> configs) {}
        public void onAudioServerDied() {}
    }
    static class Wrong {
        public long trackRecorder(IBinder token) { return 1; }
        public void recorderEvent(long id, int event) {}
        public Object updateSnapshot(int event, int id, AudioRecordingConfiguration config) { return null; }
        public void dispatchCallbacks(Object configs) {}
    }

    @Test public void sdk31AndLaterUseTheCurrentRecordingContract() {
        for (int sdk = 31; sdk <= 100; sdk++) assertTrue(RecordingAdapter.supported(sdk));
        assertFalse(RecordingAdapter.supported(30));
    }

    @Test public void fullSignaturesAndReturnTypesAreRequired() {
        for (var method : Contract.class.getDeclaredMethods())
            assertTrue(method.toString(), RecordingAdapter.signature(method, method.getName()));
        for (var method : Wrong.class.getDeclaredMethods())
            assertFalse(method.toString(), RecordingAdapter.signature(method, method.getName()));
    }
}
