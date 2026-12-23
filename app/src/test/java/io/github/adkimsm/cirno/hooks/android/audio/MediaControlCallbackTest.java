package io.github.adkimsm.cirno.hooks.android.audio;

import io.github.libxposed.api.XposedInterface;
import io.github.adkimsm.cirno.reflect.CakeHooker;
import io.github.adkimsm.cirno.services.MediaDispatchScope;
import org.junit.Test;

import java.lang.reflect.Method;
import java.lang.reflect.Proxy;

import static org.junit.Assert.*;

public class MediaControlCallbackTest {
    static class Record {
        String mPackageName = "not.cached";
        int mUserId = 10;
        int mOwnerUid = 1010042;
        int mOwnerPid = 123;
    }

    private CakeHooker.ReplacementCallback callback(String field) throws Exception {
        Method factory = SendMediaButtonHook.class.getDeclaredMethod("controlCallback", String.class);
        factory.setAccessible(true);
        return (CakeHooker.ReplacementCallback) factory.invoke(null, field);
    }

    private XposedInterface.Chain chain(Object owner, int[] calls, Object result, Throwable error) {
        return (XposedInterface.Chain) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{XposedInterface.Chain.class}, (proxy, method, args) -> {
                    return switch (method.getName()) {
                        case "getThisObject" -> owner;
                        case "proceed" -> {
                            calls[0]++;
                            assertNotNull(MediaDispatchScope.current());
                            if (error != null) throw error;
                            yield result;
                        }
                        default -> throw new AssertionError("Unexpected chain access: " + method);
                    };
                });
    }

    @Test public void coldTargetDoesNotCreateRecordAndOriginalRunsExactlyOnce() throws Throwable {
        int[] calls = {0};
        Object result = new Object();
        assertSame(result, callback(null).call(chain(new Record(), calls, result, null)));
        assertEquals(1, calls[0]);
        assertNull(MediaDispatchScope.current());
        assertNull(io.github.adkimsm.cirno.services.AppService.peek("not.cached", 10));
    }

    @Test public void originalExceptionIsNotCaughtOrRetried() throws Throwable {
        int[] calls = {0};
        RuntimeException original = new RuntimeException("platform failure");
        try {
            callback(null).call(chain(new Record(), calls, null, original));
            fail();
        } catch (RuntimeException actual) {
            assertSame(original, actual);
        }
        assertEquals(1, calls[0]);
        assertNull(MediaDispatchScope.current());
    }

    @Test public void unreadableOwnerAndDiagnosticFailureCannotSuppressOriginal() throws Throwable {
        int[] calls = {0};
        assertEquals(Boolean.FALSE, callback("missingField").call(
                chain(new Record(), calls, Boolean.FALSE, null)));
        assertEquals(1, calls[0]);
        assertNull(MediaDispatchScope.current());
    }

    @Test public void nestedControllerAndRecordForwardingProceedOnceEach() throws Throwable {
        CakeHooker.ReplacementCallback hook = callback(null);
        Record record = new Record();
        int[] outerCalls = {0};
        int[] innerCalls = {0};
        XposedInterface.Chain outer = (XposedInterface.Chain) Proxy.newProxyInstance(
                getClass().getClassLoader(), new Class<?>[]{XposedInterface.Chain.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getThisObject" -> record;
                    case "proceed" -> {
                        outerCalls[0]++;
                        MediaDispatchScope outerScope = MediaDispatchScope.current();
                        Object result = hook.call(chain(record, innerCalls, Boolean.TRUE, null));
                        assertSame(outerScope, MediaDispatchScope.current());
                        yield result;
                    }
                    default -> throw new AssertionError(method);
                });
        assertEquals(Boolean.TRUE, hook.call(outer));
        assertEquals(1, outerCalls[0]);
        assertEquals(1, innerCalls[0]);
        assertNull(MediaDispatchScope.current());
    }
}
