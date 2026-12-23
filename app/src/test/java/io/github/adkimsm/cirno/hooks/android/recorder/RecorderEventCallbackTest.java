package io.github.adkimsm.cirno.hooks.android.recorder;

import io.github.libxposed.api.XposedInterface;
import org.junit.Test;
import java.lang.reflect.Proxy;
import java.util.List;
import static org.junit.Assert.*;

public class RecorderEventCallbackTest {
    @Test public void originalIsCalledOnceAndResultIsPreserved() throws Throwable {
        int[] calls = {0};
        Object result = new Object();
        assertSame(result, RecorderEventHook.callback().call(chain(calls, result, null)));
        assertEquals(1, calls[0]);
    }

    @Test public void platformExceptionPropagatesWithoutRetry() throws Throwable {
        int[] calls = {0};
        RuntimeException failure = new RuntimeException("platform");
        try { RecorderEventHook.callback().call(chain(calls, null, failure)); fail(); }
        catch (RuntimeException actual) { assertSame(failure, actual); }
        assertEquals(1, calls[0]);
    }

    private XposedInterface.Chain chain(int[] calls, Object result, Throwable error) {
        return (XposedInterface.Chain) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{XposedInterface.Chain.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "getThisObject" -> new Object();
                    case "getArgs" -> List.of(1, 0);
                    case "proceed" -> {
                        calls[0]++;
                        if (error != null) throw error;
                        yield result;
                    }
                    default -> throw new AssertionError(method);
                });
    }
}
