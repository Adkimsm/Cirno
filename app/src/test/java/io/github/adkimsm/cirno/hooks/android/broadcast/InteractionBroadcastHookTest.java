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

    @Test public void sdk37DeliveryStateAddsQueueSlotWithoutMovingReceiverIndex() {
        for (int sdk = 34; sdk <= 38; sdk++) {
            assertArrayEquals(sdk >= 37
                            ? new Object[]{int.class, int.class, String.class, int.class}
                            : new Object[]{int.class, int.class, String.class},
                    InteractionBroadcastHook.deliveryStateArgs(sdk));
        }
    }

    @Test public void sdk37DispatchAddsReceiverIntentWithoutMovingRecordOrIndex() {
        for (int sdk = 34; sdk <= 38; sdk++) {
            var args = InteractionBroadcastHook.dispatchArgs(sdk);
            assertEquals("com.android.server.am.BroadcastProcessQueue", args[0]);
            assertEquals("com.android.server.am.BroadcastRecord", args[1]);
            assertSame(int.class, args[2]);
            assertEquals(sdk >= 37 ? 4 : 3, args.length);
            if (sdk >= 37) assertSame(android.content.Intent.class, args[3]);
        }
    }

    @Test public void entryTracksPlatformUserArgumentAcrossSdkVariants() {
        for (int sdk = 31; sdk <= 37; sdk++) {
            var args = InteractionBroadcastHook.entryArgs(sdk);
            assertSame(int.class, args[sdk >= 34 ? 16 : 15]);
            assertEquals(sdk >= 33 ? 19 : 18, args.length);
            assertEquals(sdk >= 34 ? "android.app.IApplicationThread" : "android.content.IIntentReceiver", args[7]);
            if (sdk >= 34) assertEquals("android.app.BackgroundStartPrivileges", args[17]);
        }
    }

    @Test public void directEntryTracksIntentTypeAndUserAcrossSdkVariants() {
        for (int sdk = 31; sdk <= 37; sdk++) {
            var args = InteractionBroadcastHook.directEntryArgs(sdk);
            assertEquals(sdk >= 33 ? 16 : 15, args.length);
            assertSame(android.content.Intent.class, args[2]);
            assertSame(String.class, args[3]);
            assertSame(int.class, args[args.length - 1]);
        }
    }

    @Test public void backportedDirectEntryAddsOnlyOneArrayAndPreservesIntentTypeAndUser() {
        var legacy = InteractionBroadcastHook.directEntryArgs(31);
        var backport = InteractionBroadcastHook.directEntryArgs(33);
        assertEquals(15, legacy.length);
        assertEquals(16, backport.length);
        assertArrayEquals(java.util.Arrays.copyOf(legacy, 10), java.util.Arrays.copyOf(backport, 10));
        assertSame(String[].class, legacy[8]);
        assertSame(String[].class, legacy[9]);
        assertSame(String[].class, backport[10]);
        assertArrayEquals(java.util.Arrays.copyOfRange(legacy, 10, legacy.length),
                java.util.Arrays.copyOfRange(backport, 11, backport.length));
        assertSame(android.content.Intent.class, backport[2]);
        assertSame(String.class, backport[3]);
        assertSame(int.class, backport[backport.length - 1]);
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

    @Test public void sdk37CollectAddsIncludedPackagesWithoutMovingUsers() {
        for (int sdk = 31; sdk <= 37; sdk++) {
            var args = InteractionBroadcastHook.collectArgs(sdk);
            assertSame(android.content.Intent.class, args[0]);
            assertSame(String.class, args[1]);
            assertSame(int.class, args[2]);
            if (sdk >= 35) assertSame(int.class, args[3]);
            assertSame(int[].class, args[sdk >= 35 ? 4 : 3]);
            assertSame(int[].class, args[sdk >= 35 ? 5 : 4]);
            assertEquals(sdk >= 37 ? 7 : sdk >= 35 ? 6 : 5, args.length);
            if (sdk >= 37) assertSame(String[].class, args[6]);
        }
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
