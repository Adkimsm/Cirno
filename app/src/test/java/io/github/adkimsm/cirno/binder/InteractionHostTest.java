package io.github.adkimsm.cirno.binder;

import org.junit.Test;

import static org.junit.Assert.*;

public class InteractionHostTest {
    @Test public void legacyChooserAndSyntheticResolverHaveDifferentExactProcesses() {
        assertSame(InteractionHost.LEGACY_CHOOSER, InteractionHost.fromProcess("android", "android:ui"));
        assertSame(InteractionHost.LEGACY_RESOLVER, InteractionHost.fromProcess("android", "system:ui"));
        assertNull(InteractionHost.fromProcess("android", "system_server"));
        assertSame(InteractionHost.PROFILE_FORWARDER, InteractionHost.fromProcess("android", "system"));
        assertNull(InteractionHost.fromProcess("android", "android:other"));
    }

    @Test public void sharedUidOrCopiedHostProcessNameCannotChangePackageIdentity() {
        assertSame(InteractionHost.SYSTEM_UI, InteractionHost.fromProcess("com.android.systemui", "com.android.systemui"));
        assertSame(InteractionHost.MODULE_CHOOSER,
                InteractionHost.fromProcess("com.android.intentresolver", "com.android.intentresolver"));
        assertNull(InteractionHost.fromProcess("fake.resolver", "com.android.intentresolver"));
        assertNull(InteractionHost.fromProcess("com.android.systemui", "com.android.systemui:other"));
        assertNull(InteractionHost.fromProcess("com.android.intentresolver", "system:ui"));
    }
}
