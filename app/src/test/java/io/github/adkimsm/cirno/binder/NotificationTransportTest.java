package io.github.adkimsm.cirno.binder;

import org.junit.Test;

import static org.junit.Assert.*;

public class NotificationTransportTest {
    @Test public void onlyVerifiedSystemPickerAndForwarderDestinationsArePrepared() {
        assertTrue(NotificationInteraction.systemActivity("android", "com.android.internal.app.ChooserActivity", "android:ui"));
        assertTrue(NotificationInteraction.systemActivity("android", "com.android.internal.app.ResolverActivity", "system:ui"));
        assertTrue(NotificationInteraction.systemActivity("android", "com.android.internal.app.ForwardIntentToParent", "system"));
        assertTrue(NotificationInteraction.systemActivity("com.android.intentresolver", "com.android.intentresolver.ResolverActivity", "com.android.intentresolver"));
        assertFalse(NotificationInteraction.systemActivity("android", "com.android.internal.app.ChooserActivity", "system"));
        assertFalse(NotificationInteraction.systemActivity("android", "com.android.internal.app.OtherActivity", "android:ui"));
        assertFalse(NotificationInteraction.systemActivity("fake", "com.android.internal.app.ResolverActivity", "system:ui"));
    }

    @Test public void repliesKeepAmsTransportWhileActionsUseAtms() {
        assertFalse(InteractionProtocol.usesActivitySender(InteractionProtocol.NOTIFICATION_BODY));
        assertFalse(InteractionProtocol.usesActivitySender(InteractionProtocol.NOTIFICATION_REPLY));
        assertTrue(InteractionProtocol.usesActivitySender(InteractionProtocol.NOTIFICATION_ACTION));
        assertTrue(InteractionProtocol.usesActivitySender(InteractionProtocol.NOTIFICATION_REMOTE_VIEW));
    }
}
