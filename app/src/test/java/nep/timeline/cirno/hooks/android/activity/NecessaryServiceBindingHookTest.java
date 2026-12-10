package nep.timeline.cirno.hooks.android.activity;

import org.junit.Test;

import static org.junit.Assert.*;

public class NecessaryServiceBindingHookTest {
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
}
