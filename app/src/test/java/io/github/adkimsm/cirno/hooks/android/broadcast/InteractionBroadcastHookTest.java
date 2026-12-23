package io.github.adkimsm.cirno.hooks.android.broadcast;

import org.junit.Test;

import static org.junit.Assert.*;

public class InteractionBroadcastHookTest {
    static class OptimizedRecord {
        static String deliveryStateToString(int state) { return state == 1 ? "DELIVERED" : "PENDING"; }
    }

    static class RecordWithField {
        static final int DELIVERY_DELIVERED = 7;
    }

    static class UnknownRecord {
        static String deliveryStateToString(int state) { return "UNKNOWN"; }
    }

    @Test public void optimizedRecordVerifiesInlinedDeliveredState() {
        assertEquals(1, InteractionBroadcastHook.deliveredState(OptimizedRecord.class));
    }

    @Test public void declaredDeliveredStateRemainsAuthoritative() {
        assertEquals(7, InteractionBroadcastHook.deliveredState(RecordWithField.class));
    }

    @Test public void unknownInlinedDeliveredStateIsRejected() {
        assertThrows(IllegalStateException.class, () -> InteractionBroadcastHook.deliveredState(UnknownRecord.class));
        assertThrows(NoSuchMethodError.class, () -> InteractionBroadcastHook.deliveredState(Object.class));
    }

    static class Android15Ams {
        final Object mReceiverResolver = new Object();

        java.util.List<?> collectReceiverComponents(android.content.Intent intent, String type, int uid, int pid,
                                                    int[] users, int[] allowList) {
            return java.util.List.of();
        }
    }

    static class BackportedAms {
        final Android15Ams mBroadcastController = new Android15Ams();
    }

    @Test public void sdk35UsesAmsWhenItOwnsBroadcastCollection() {
        var ams = new Android15Ams();
        assertFalse(InteractionBroadcastHook.collectsInController(35, ams.getClass()));
        assertSame(ams.mReceiverResolver, InteractionBroadcastHook.receiverResolver(35, ams));
    }

    @Test public void sdk35SupportsBackportedBroadcastController() {
        var ams = new BackportedAms();
        assertTrue(InteractionBroadcastHook.collectsInController(35, ams.getClass()));
        assertSame(ams.mBroadcastController.mReceiverResolver, InteractionBroadcastHook.receiverResolver(35, ams));
    }

    static class PixelController {
        java.util.List<?> collectReceiverComponents(android.content.Intent intent, String type, int uid, int pid,
                                                    int[] users, int[] allowList, String[] includedPackages) {
            return java.util.List.of();
        }
    }

    @Test public void android16AcceptsIncludedPackagesOnlyWhenStandardCollectionIsMissing() {
        assertArrayEquals(InteractionBroadcastHook.collectArgs(36),
                InteractionBroadcastHook.collectArgs(36, Android15Ams.class));
        assertArrayEquals(InteractionBroadcastHook.collectArgs(37),
                InteractionBroadcastHook.collectArgs(36, PixelController.class));
        assertArrayEquals(InteractionBroadcastHook.collectArgs(35),
                InteractionBroadcastHook.collectArgs(35, PixelController.class));
    }

    @Test public void deliveryIndexMustIdentifyTheOriginalFilterEvenIfItMoved() {
        var original = new String("receiver");
        var replacement = new String("receiver");
        var receivers = java.util.List.of(replacement, original);
        assertFalse(InteractionBroadcastHook.matchesDeliveryReceiver(receivers, original, 0));
        assertTrue(InteractionBroadcastHook.matchesDeliveryReceiver(receivers, original, 1));
        assertFalse(InteractionBroadcastHook.matchesDeliveryReceiver(receivers, original, 2));
        assertTrue(InteractionBroadcastHook.matchesDeliveryReceiver(receivers, original, -1));
        assertFalse(InteractionBroadcastHook.matchesDeliveryReceiver(java.util.List.of(replacement), original, -1));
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
