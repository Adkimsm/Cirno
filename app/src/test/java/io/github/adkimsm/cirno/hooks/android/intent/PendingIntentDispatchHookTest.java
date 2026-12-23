package io.github.adkimsm.cirno.hooks.android.intent;

import io.github.adkimsm.cirno.services.BackgroundStartRuntime;
import org.junit.Test;

import static org.junit.Assert.*;

public class PendingIntentDispatchHookTest {
    @Test public void automaticProxyEvidenceBelongsOnlyToTheCurrentActualDispatch() throws Exception {
        var dispatches = PendingIntentDispatchHook.class.getDeclaredField("DISPATCHES");
        var automatic = PendingIntentDispatchHook.class.getDeclaredField("AUTOMATIC");
        dispatches.setAccessible(true);
        automatic.setAccessible(true);
        @SuppressWarnings("unchecked") var current = (ThreadLocal<PendingIntentDispatchHook.Dispatch>) dispatches.get(null);
        @SuppressWarnings("unchecked") var flag = (ThreadLocal<Boolean>) automatic.get(null);
        long epoch = BackgroundStartRuntime.beginInstallation();
        var dispatch = new PendingIntentDispatchHook.Dispatch(new Object(), new Object(), 1000, 42, null,
                epoch, 10001, "creator", false, false, false);
        try {
            current.set(dispatch);
            flag.set(true);
            assertTrue(PendingIntentDispatchHook.automatic(dispatch));
            assertFalse(PendingIntentDispatchHook.automatic(null));
            var other = new PendingIntentDispatchHook.Dispatch(dispatch.original(), dispatch.actual(), 1000, 42, null,
                    epoch, 10001, "creator", false, false, false);
            assertFalse(PendingIntentDispatchHook.automatic(other));
            flag.set(false);
            assertFalse(PendingIntentDispatchHook.automatic(dispatch));
            flag.set(true);
            BackgroundStartRuntime.beginInstallation();
            assertFalse(PendingIntentDispatchHook.automatic(dispatch));
        } finally {
            current.remove();
            flag.remove();
            BackgroundStartRuntime.markStopped(BackgroundStartRuntime.beginStopping());
        }
    }

    @Test public void dispatchMatchesActualRecordByIdentityAndEpoch() {
        long epoch = BackgroundStartRuntime.beginInstallation();
        Object original = new String("record");
        Object actual = new String("record");
        try {
            var dispatch = new PendingIntentDispatchHook.Dispatch(original, actual, 10001, 13, null,
                     epoch, 10002, "creator", true, false, false);
            assertTrue(dispatch.matches(actual));
            assertFalse(dispatch.matches(original));
            assertFalse(dispatch.matches(new String("record")));
            assertFalse(dispatch.matches(null));
            BackgroundStartRuntime.beginInstallation();
            assertFalse(dispatch.matches(actual));
        } finally {
            BackgroundStartRuntime.markStopped(BackgroundStartRuntime.beginStopping());
        }
    }

    @Test public void onlyOrdinaryServiceDispatchCorrelatesToItsCreatorArguments() {
        var service = new PendingIntentDispatchHook.Dispatch(null, new Object(), 10001, 13, null,
                 0, 10002, "creator", true, false, false);
        var notService = new PendingIntentDispatchHook.Dispatch(null, service.actual(), service.uid(),
                 service.pid(), null, 0, service.creatorUid(), service.creatorPackage(), false, true, false);
        assertTrue(service.isOrdinaryService(10002, "creator"));
        assertFalse(service.isOrdinaryService(10001, "creator"));
        assertFalse(service.isOrdinaryService(10002, "other"));
        assertFalse(notService.isOrdinaryService(10002, "creator"));
    }

    @Test public void foregroundServiceTransportCannotBecomeAnOrdinaryServiceGrant() {
        var service = new PendingIntentDispatchHook.Dispatch(null, new Object(), 10001, 13, null,
                0, 10002, "creator", false, false, true);
        assertTrue(service.isService(10002, "creator", true));
        assertFalse(service.isService(10002, "creator", false));
        assertFalse(service.isOrdinaryService(10002, "creator"));
        assertFalse(service.isService(10001, "creator", true));
        assertFalse(service.isService(10002, "other", true));
    }

    @Test public void mediaStackUsesTheExactVersionedPlatformBatchContract() {
        for (int sdk = 31; sdk <= 38; sdk++) {
            var candidates = PendingIntentDispatchHook.activityBatchCandidates(sdk);
            assertEquals(sdk == 35 ? 2 : 1, candidates.length);
            Object[] args = candidates[0];
            assertEquals(14, args.length);
            assertEquals("android.app.IApplicationThread", args[0]);
            assertEquals(android.content.Intent[].class, args[6]);
            assertEquals(String[].class, args[7]);
            assertEquals("com.android.server.am.PendingIntentRecord", args[12]);
            assertEquals(sdk == 34 || sdk == 35 ? "android.app.BackgroundStartPrivileges" : boolean.class, args[13]);
            if (sdk == 35) {
                Object[] expected = args.clone();
                expected[13] = boolean.class;
                assertArrayEquals(expected, candidates[1]);
            }
        }
    }
}
