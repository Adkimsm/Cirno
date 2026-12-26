package io.github.adkimsm.cirno.binder;

import org.junit.Test;

import static org.junit.Assert.*;

public class InteractionHostTest {
    @Test public void onlySystemUiExactProcessIsRecognizedAsInteractionHost() {
        assertSame(InteractionHost.SYSTEM_UI, InteractionHost.fromProcess("com.android.systemui", "com.android.systemui"));
        assertNull(InteractionHost.fromProcess("com.android.systemui", "com.android.systemui:other"));
        assertNull(InteractionHost.fromProcess("android", "android:ui"));
        assertNull(InteractionHost.fromProcess("android", "system:ui"));
        assertNull(InteractionHost.fromProcess("android", "system_server"));
        assertNull(InteractionHost.fromProcess("android", "system"));
        assertNull(InteractionHost.fromProcess("com.android.intentresolver", "com.android.intentresolver"));
        assertNull(InteractionHost.fromProcess("fake.systemui", "com.android.systemui"));
    }
}
