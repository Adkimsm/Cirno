package nep.timeline.cirno.framework;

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

    private List<Executable> resolve(Class<?> owner, boolean oneUi) throws Throwable {
        return HookTarget.methodWithFallback(owner.getName(), "event", new Object[]{String.class, int.class},
                oneUi ? new Object[]{int.class, String.class} : null, null).resolve(owner.getClassLoader());
    }

    @Test public void delegatingOverloadsSelectOriginalOnly() throws Throwable {
        var original = List.of(Both.class.getDeclaredMethod("event", String.class, int.class));
        assertEquals(original, resolve(Both.class, false));
        assertEquals(original, resolve(Both.class, true));
    }

    @Test public void missingOriginalDoesNotEnableFallbackOnOtherRoms() throws Throwable {
        assertEquals(List.of(), resolve(ReorderedOnly.class, false));
    }

    @Test public void missingOriginalSelectsOneUiFallbackOnce() throws Throwable {
        assertEquals(List.of(ReorderedOnly.class.getDeclaredMethod("event", int.class, String.class)),
                resolve(ReorderedOnly.class, true));
    }
}
