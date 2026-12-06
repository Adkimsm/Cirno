package nep.timeline.cirno.hooks.android.intent;

import nep.timeline.cirno.services.BackgroundStartRuntime;
import org.junit.Test;

import static org.junit.Assert.*;

public class PendingIntentDispatchHookTest {
    @Test public void dispatchMatchesActualRecordByIdentityAndEpoch() {
        long epoch = BackgroundStartRuntime.beginInstallation();
        Object original = new String("record");
        Object actual = new String("record");
        try {
            var dispatch = new PendingIntentDispatchHook.Dispatch(original, actual, 10001, 13, null,
                    epoch, 10002, "creator", true);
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
                0, 10002, "creator", true);
        var notService = new PendingIntentDispatchHook.Dispatch(null, service.actual(), service.uid(),
                service.pid(), null, 0, service.creatorUid(), service.creatorPackage(), false);
        assertTrue(service.isOrdinaryService(10002, "creator"));
        assertFalse(service.isOrdinaryService(10001, "creator"));
        assertFalse(service.isOrdinaryService(10002, "other"));
        assertFalse(notService.isOrdinaryService(10002, "creator"));
    }
}
