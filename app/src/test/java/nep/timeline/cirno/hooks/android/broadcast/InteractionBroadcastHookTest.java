package nep.timeline.cirno.hooks.android.broadcast;

import org.junit.Test;

import static org.junit.Assert.*;

public class InteractionBroadcastHookTest {
    @Test public void entryTracksPlatformUserArgumentAcrossSdkVariants() {
        for (int sdk = 31; sdk <= 36; sdk++) {
            var args = InteractionBroadcastHook.entryArgs(sdk);
            assertSame(int.class, args[sdk >= 34 ? 16 : 15]);
            assertEquals(sdk >= 33 ? 19 : 18, args.length);
            assertEquals(sdk >= 34 ? "android.app.IApplicationThread" : "android.content.IIntentReceiver", args[7]);
            if (sdk >= 34) assertEquals("android.app.BackgroundStartPrivileges", args[17]);
        }
    }

    @Test public void directEntryTracksIntentTypeAndUserAcrossSdkVariants() {
        for (int sdk = 31; sdk <= 36; sdk++) {
            var args = InteractionBroadcastHook.directEntryArgs(sdk);
            assertEquals(sdk >= 33 ? 16 : 15, args.length);
            assertSame(android.content.Intent.class, args[2]);
            assertSame(String.class, args[3]);
            assertSame(int.class, args[args.length - 1]);
        }
    }

    @Test public void equalReplacementFilterDoesNotMatchOriginalRegistration() {
        var original = new String("receiver");
        var replacement = new String("receiver");
        assertEquals(original, replacement);
        assertTrue(InteractionBroadcastHook.containsRegistration(java.util.List.of(original), original));
        assertFalse(InteractionBroadcastHook.containsRegistration(java.util.List.of(replacement), original));
        assertEquals(1, InteractionBroadcastHook.identityIndex(java.util.List.of(replacement, original), original));
        assertEquals(-1, InteractionBroadcastHook.identityIndex(java.util.List.of(replacement), original));
    }
}
