package io.github.adkimsm.cirno.hooks.android.location;

import io.github.libxposed.api.XposedInterface;
import org.junit.Test;
import java.lang.reflect.Proxy;
import java.util.List;
import static org.junit.Assert.*;

public class ProviderReplacementCallbackTest {
    @Test public void bothVersionFamiliesPreserveOriginalResultAndInvokeOnce() throws Throwable {
        for (int sdk = 31; sdk <= 36; sdk++) {
            int[] calls = {0};
            Object result = new Object();
            assertSame(result, ProviderRegistrationHook.replacement(sdk).call(chain(calls, result, null)));
            assertEquals(1, calls[0]);
        }
    }

    @Test public void originalFailurePropagatesAndScopeIsCleared() throws Throwable {
        int[] calls = {0};
        RuntimeException error = new RuntimeException("platform");
        try { ProviderRegistrationHook.replacement(34).call(chain(calls, null, error)); fail(); }
        catch (RuntimeException actual) { assertSame(error, actual); }
        assertEquals(1, calls[0]);
        var field = ProviderRegistrationHook.class.getDeclaredField("REPLACING");
        field.setAccessible(true);
        assertTrue(((java.util.ArrayDeque<?>) ((ThreadLocal<?>) field.get(null)).get()).isEmpty());
    }

    private XposedInterface.Chain chain(int[] calls, Object result, Throwable error) {
        Object manager = new Object();
        return (XposedInterface.Chain) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{XposedInterface.Chain.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "getThisObject" -> manager;
                    case "getArgs" -> List.of(new Object(), new Object(), new Object(), new Object());
                    case "proceed" -> {
                        calls[0]++;
                        if (error != null) throw error;
                        yield result;
                    }
                    default -> throw new AssertionError(method);
                });
    }
}
