package io.github.adkimsm.cirno.hooks.android.activity;

import org.junit.Test;

import static org.junit.Assert.*;

public class NecessaryServiceBindingHookTest {
    static class IntOnlyController {
        boolean bindConnection(android.content.ServiceConnection connection, int flags) { return true; }
    }

    static class ExtendedController {
        boolean bindConnection(android.content.ServiceConnection connection, int flags) { return true; }
        boolean bindConnection(android.content.ServiceConnection connection, long flags) { return true; }
    }

    static class BindFlagsController {
        boolean bindConnection(android.content.ServiceConnection connection, android.content.Context.BindServiceFlags flags) { return true; }
    }

    static class MixedBindFlagsController {
        boolean bindConnection(android.content.ServiceConnection connection, android.content.Context.BindServiceFlags flags) { return true; }
        boolean bindConnection(android.content.ServiceConnection connection, int flags) { return true; }
    }

    static class InvalidBindFlagsController {
        int bindConnection(android.content.ServiceConnection connection, android.content.Context.BindServiceFlags flags) { return 0; }
    }

    static class InvalidController {
        int bindConnection(android.content.ServiceConnection connection, int flags) { return 0; }
    }

    static class Controller {
        final class MainConnection { Controller owner() { return Controller.this; } }
        final class BackgroundConnection { Controller owner() { return Controller.this; } }
        static final class VisibleConnection {}
    }

    private boolean matches(Object owner, Object connection) {
        return NecessaryServiceBindingHook.matchesImeConnection(owner, connection, Controller.MainConnection.class,
                Controller.VisibleConnection.class, Controller.BackgroundConnection.class);
    }

    @Test public void sdk37ConnectionsDoNotNeedToBePublishedBeforeBinding() {
        var owner = new Controller();
        assertTrue(matches(owner, owner.new MainConnection()));
        assertTrue(matches(owner, owner.new BackgroundConnection()));
        assertTrue(matches(owner, new Controller.VisibleConnection()));
    }

    @Test public void sdk37RejectsAnotherControllerAndUnrecognizedConnections() {
        var owner = new Controller();
        var other = new Controller();
        assertFalse(matches(owner, other.new MainConnection()));
        assertFalse(matches(owner, other.new BackgroundConnection()));
        assertFalse(matches(owner, new Object()));
        assertFalse(matches(owner, null));
    }

    @Test public void sdk37IntOnlyBuildDoesNotRequireBackgroundBinding() {
        var methods = NecessaryServiceBindingHook.imeBindingMethods(IntOnlyController.class, false);
        assertEquals(1, methods.size());
        assertSame(int.class, methods.getFirst().getParameterTypes()[1]);
        var owner = new Controller();
        assertTrue(NecessaryServiceBindingHook.matchesImeConnection(owner, owner.new MainConnection(),
                Controller.MainConnection.class, Controller.VisibleConnection.class, null));
        assertTrue(NecessaryServiceBindingHook.matchesImeConnection(owner, new Controller.VisibleConnection(),
                Controller.MainConnection.class, Controller.VisibleConnection.class, null));
        for (Object connection : new Object[]{new Controller().new MainConnection(), owner.new BackgroundConnection(), new Object(), null})
            assertFalse(NecessaryServiceBindingHook.matchesImeConnection(owner, connection,
                    Controller.MainConnection.class, Controller.VisibleConnection.class, null));
    }

    @Test public void sdk37BackgroundBuildRequiresBothOverloads() {
        var methods = NecessaryServiceBindingHook.imeBindingMethods(ExtendedController.class, true);
        assertEquals(2, methods.size());
        assertSame(int.class, methods.get(0).getParameterTypes()[1]);
        assertSame(long.class, methods.get(1).getParameterTypes()[1]);
    }

    @Test public void sdk37BindServiceFlagsBuildUsesUnifiedOverload() {
        for (boolean background : new boolean[]{false, true}) {
            var methods = NecessaryServiceBindingHook.imeBindingMethods(BindFlagsController.class, background);
            assertEquals(1, methods.size());
            assertSame(android.content.Context.BindServiceFlags.class, methods.getFirst().getParameterTypes()[1]);
            assertTrue(NecessaryServiceBindingHook.usesBindServiceFlags(methods));
        }
        assertFalse(NecessaryServiceBindingHook.usesBindServiceFlags(
                NecessaryServiceBindingHook.imeBindingMethods(IntOnlyController.class, false)));
    }

    @Test public void sdk37RejectsIncompleteOrUnknownBindingContracts() {
        assertThrows(IllegalStateException.class,
                () -> NecessaryServiceBindingHook.imeBindingMethods(IntOnlyController.class, true));
        assertThrows(IllegalStateException.class,
                () -> NecessaryServiceBindingHook.imeBindingMethods(ExtendedController.class, false));
        assertThrows(IllegalStateException.class,
                () -> NecessaryServiceBindingHook.imeBindingMethods(InvalidController.class, false));
        assertThrows(IllegalStateException.class,
                () -> NecessaryServiceBindingHook.imeBindingMethods(MixedBindFlagsController.class, false));
        assertThrows(IllegalStateException.class,
                () -> NecessaryServiceBindingHook.imeBindingMethods(InvalidBindFlagsController.class, false));
        assertThrows(NoSuchMethodError.class,
                () -> NecessaryServiceBindingHook.imeBindingMethods(Object.class, false));
    }
}
