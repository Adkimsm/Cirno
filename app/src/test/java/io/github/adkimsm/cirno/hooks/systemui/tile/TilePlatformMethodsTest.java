package io.github.adkimsm.cirno.hooks.systemui.tile;

import static org.junit.Assert.*;

import org.junit.Test;

public class TilePlatformMethodsTest {
    interface Service {}
    static class Manager implements Service {}
    static class OtherService implements Service {}
    static class Token implements Runnable { public void run() {} }
    static class Executor {
        public Token executeDelayed(Runnable action, long delay) { return new Token(); }
        public void setBindService(boolean bind) {}
    }

    @Test public void acceptsInterfaceAndNarrowedServiceButRejectsUnrelatedOwners() {
        TilePlatformMethods.requireServiceType(Service.class, Service.class, Manager.class);
        TilePlatformMethods.requireServiceType(Manager.class, Service.class, Manager.class);
        assertThrows(IllegalStateException.class,
                () -> TilePlatformMethods.requireServiceType(Object.class, Service.class, Manager.class));
        assertThrows(IllegalStateException.class,
                () -> TilePlatformMethods.requireServiceType(OtherService.class, Service.class, Manager.class));
    }

    @Test public void acceptsCovariantExecutorResultButKeepsExactArgumentsAndPrimitiveReturns() {
        assertNotNull(TilePlatformMethods.find(Executor.class, "executeDelayed", Runnable.class, Runnable.class, long.class));
        assertNull(TilePlatformMethods.find(Executor.class, "executeDelayed", Runnable.class, Runnable.class, int.class));
        assertNull(TilePlatformMethods.find(Executor.class, "setBindService", boolean.class, boolean.class));
        assertNotNull(TilePlatformMethods.find(Executor.class, "setBindService", void.class, boolean.class));
        assertNull(TilePlatformMethods.find(Executor.class, "bindServices", boolean.class));
    }

    @Test public void binderSendRequiresExactServiceAndDialogIdentity() {
        Object service = new Object(), dialog = new Object();
        assertTrue(TilePlatformMethods.matchesSend(service, service, dialog, dialog));
        assertFalse(TilePlatformMethods.matchesSend(service, new Object(), dialog, dialog));
        assertFalse(TilePlatformMethods.matchesSend(service, service, dialog, new Object()));
        assertFalse(TilePlatformMethods.matchesSend(null, null, dialog, dialog));
        assertFalse(TilePlatformMethods.matchesSend(service, service, null, null));
    }
}
