package io.github.adkimsm.cirno.hooks.android.recorder;

import io.github.libxposed.api.XposedInterface;
import org.junit.Test;
import java.lang.reflect.Proxy;
import java.util.List;
import static org.junit.Assert.*;

public class RecordingMonitorCallbackTest {
    @Test public void captureFailureStillRunsOriginalOnceAndPreservesNullNoChange() throws Throwable {
        var hook = new RecordingMonitorHook(getClass().getClassLoader());
        for (var callback : List.of(hook.track(false), hook.update())) {
            int[] calls = {0};
            assertNull(callback.call(chain(calls, null, null)));
            assertEquals(1, calls[0]);
        }
    }

    @Test public void captureFailureDoesNotReplaceOriginalExceptionOrRetry() throws Throwable {
        var hook = new RecordingMonitorHook(getClass().getClassLoader());
        for (var callback : List.of(hook.track(false), hook.update())) {
            int[] calls = {0};
            RuntimeException failure = new RuntimeException("platform");
            try { callback.call(chain(calls, null, failure)); fail(); }
            catch (RuntimeException actual) { assertSame(failure, actual); }
            assertEquals(1, calls[0]);
        }
    }

    @Test public void successfulReturnSurvivesPostCaptureFailure() throws Throwable {
        var hook = new RecordingMonitorHook(getClass().getClassLoader());
        int[] calls = {0};
        assertEquals(42, hook.track(false).call(chain(calls, 42, null)));
        assertEquals(1, calls[0]);
    }

    private XposedInterface.Chain chain(int[] calls, Object result, Throwable error) {
        return (XposedInterface.Chain) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{XposedInterface.Chain.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "getThisObject" -> new Object();
                    case "getArgs" -> List.of(0, 1);
                    case "proceed" -> {
                        calls[0]++;
                        if (error != null) throw error;
                        yield result;
                    }
                    default -> throw new AssertionError(method);
                });
    }
}
