package io.github.adkimsm.cirno.hooks.android.location;

import io.github.libxposed.api.XposedInterface;
import org.junit.Test;

import java.lang.reflect.Proxy;
import java.util.List;

import static org.junit.Assert.*;

public class LocationRequestCallbackTest {
    @Test public void contextFailureStillProceedsOnceAndPreservesResult() throws Throwable {
        int[] calls = {0};
        Object result = new Object();
        XposedInterface.Chain chain = chain(calls, result, null);
        assertSame(result, ListenerRegisterHook.context(2).call(chain));
        assertEquals(1, calls[0]);
        assertNull(io.github.adkimsm.cirno.services.LocationRequestScope.current());
    }

    @Test public void platformExceptionIsNeverSwallowedOrRetried() throws Throwable {
        int[] calls = {0};
        RuntimeException error = new RuntimeException("platform failure");
        try { ListenerRegisterHook.context(0).call(chain(calls, null, error)); fail(); }
        catch (RuntimeException actual) { assertSame(error, actual); }
        assertEquals(1, calls[0]);
        assertNull(io.github.adkimsm.cirno.services.LocationRequestScope.current());
    }

    private XposedInterface.Chain chain(int[] calls, Object result, Throwable error) {
        return (XposedInterface.Chain) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{XposedInterface.Chain.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "getArgs" -> List.of(new Object());
                    case "proceed" -> {
                        calls[0]++;
                        if (error != null) throw error;
                        yield result;
                    }
                    default -> throw new AssertionError(method);
                });
    }
}
