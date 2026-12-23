package io.github.adkimsm.cirno.framework;

import java.lang.reflect.Executable;
import java.util.List;
import org.junit.Test;
import static org.junit.Assert.assertEquals;

public class HookSignatureIsolationTest {
    static class Both {
        void event(String name, int id) { event(id, name); }
        void event(int id, String name) {}
    }
    static class ReorderedOnly {
        void event(int id, String name) {}
    }
    static class Neither {}

    private List<Executable> resolve(Class<?> owner, boolean samsung, int sdk) throws Throwable {
        return HookTarget.methodWithFallback(owner.getName(), "event", new Object[]{String.class, int.class},
                samsung && sdk >= 37 ? new Object[]{int.class, String.class} : null, null).resolve(owner.getClassLoader());
    }

    @Test public void delegatingOverloadsSelectOriginalOnly() throws Throwable {
        var original = List.of(Both.class.getDeclaredMethod("event", String.class, int.class));
        for (boolean samsung : new boolean[]{false, true}) {
            for (int sdk : new int[]{36, 37, 38}) {
                assertEquals(original, resolve(Both.class, samsung, sdk));
            }
        }
    }

    @Test public void missingOriginalDoesNotEnableFallbackOnOtherRoms() throws Throwable {
        for (int sdk : new int[]{36, 37, 38}) {
            assertEquals(List.of(), resolve(ReorderedOnly.class, false, sdk));
        }
    }

    @Test public void missingOriginalDoesNotEnableFallbackOnOlderSamsung() throws Throwable {
        assertEquals(List.of(), resolve(ReorderedOnly.class, true, 36));
    }

    @Test public void missingOriginalSelectsSamsungAndroid17FallbackOnce() throws Throwable {
        var fallback = List.of(ReorderedOnly.class.getDeclaredMethod("event", int.class, String.class));
        assertEquals(fallback, resolve(ReorderedOnly.class, true, 37));
        assertEquals(fallback, resolve(ReorderedOnly.class, true, 38));
    }

    @Test public void missingBothSignaturesResolvesNoTargets() throws Throwable {
        for (boolean samsung : new boolean[]{false, true}) {
            for (int sdk : new int[]{36, 37, 38}) {
                assertEquals(List.of(), resolve(Neither.class, samsung, sdk));
            }
        }
    }
}
