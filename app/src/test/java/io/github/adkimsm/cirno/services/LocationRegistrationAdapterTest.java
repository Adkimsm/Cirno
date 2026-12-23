package io.github.adkimsm.cirno.services;

import org.junit.Test;

import java.lang.reflect.Method;
import java.util.Arrays;

import static org.junit.Assert.*;

public class LocationRegistrationAdapterTest {
    static class Registration {}
    static class Old {
        void onRegistrationAdded(Object key, Registration registration) {}
        void onRegistrationRemoved(Object key, Registration registration) {}
        void onRegistrationReplaced(Object key, Registration old, Registration replacement) {}
    }
    static class New {
        void onRegistrationAdded(Object key, Registration registration) {}
        void onRegistrationRemoved(Object key, Registration registration) {}
        void onRegistrationReplaced(Object key, Registration old, Object newKey, Registration replacement) {}
    }
    static class Wrong {
        boolean onRegistrationAdded(Object key, Registration registration) { return true; }
        void onRegistrationRemoved(String key, Registration registration) {}
        void onRegistrationReplaced(Object key, Object old, Object replacement) {}
    }

    private long matches(Class<?> type, int sdk) {
        return Arrays.stream(type.getDeclaredMethods()).filter(method ->
                LocationRegistrationAdapter.isEvent(method, sdk, Registration.class)).count();
    }

    @Test public void allSixFixedSdkBranchesMatchTheirOwnReplacementContract() {
        for (int sdk = 31; sdk <= 36; sdk++) {
            assertEquals(3, matches(sdk <= 33 ? Old.class : New.class, sdk));
            assertEquals(2, matches(sdk <= 33 ? New.class : Old.class, sdk));
            assertEquals(0, matches(Wrong.class, sdk));
        }
    }

    @Test public void newerSdkUsesLatestRegistrationBranch() {
        assertEquals(3, matches(New.class, 37));
        assertTrue(LocationRegistrationAdapter.supported(37));
        assertTrue(LocationRegistrationAdapter.supported(100));
        assertEquals(0, matches(Old.class, 30));
        try { new LocationRegistrationAdapter(30); fail(); }
        catch (IllegalArgumentException expected) { }
    }

    @Test public void continuousProvidersExcludePassiveAndNonListenerRequests() {
        for (String provider : new String[]{"gps", "network", "fused", "oem.custom"}) {
            assertTrue(LocationRegistrationAdapter.continuous(provider, 1000, true));
            assertFalse(LocationRegistrationAdapter.continuous(provider, Long.MAX_VALUE, true));
            assertFalse(LocationRegistrationAdapter.continuous(provider, 1000, false));
        }
        assertFalse(LocationRegistrationAdapter.continuous("passive", 1000, true));
        assertFalse(LocationRegistrationAdapter.continuous(null, 1000, true));
    }

    static class Parent { private final Object mRegistrations = new Object(); }
    static class Child extends Parent { private final Object mLock = new Object(); }

    @Test public void inheritedMapAndExactVersionLockAreResolvedWithoutGuessing() throws Exception {
        Child manager = new Child();
        assertNotNull(LocationRegistrationAdapter.field(manager, "mRegistrations"));
        assertSame(manager.mLock, new LocationRegistrationAdapter(31).lock(manager));
        try { new LocationRegistrationAdapter(34).lock(manager); fail(); }
        catch (NoSuchFieldException expected) { }
    }

    static class LockedMap extends java.util.AbstractMap<Object, Object> {
        final Object outer;
        final boolean requiresMapLock;
        LockedMap(Object outer, boolean requiresMapLock) {
            this.outer = outer;
            this.requiresMapLock = requiresMapLock;
        }
        @Override public java.util.Set<java.util.Map.Entry<Object, Object>> entrySet() {
            assertTrue(Thread.holdsLock(outer));
            assertEquals(requiresMapLock, Thread.holdsLock(this));
            return java.util.Set.of();
        }
    }
    static class OldManager {
        final Object mLock = new Object();
        final Object mRegistrations = new LockedMap(mLock, true);
    }
    static class NewManager {
        final Object mMultiplexerLock = new Object();
        final Object mRegistrations = new LockedMap(mMultiplexerLock, false);
    }

    @Test public void snapshotsFollowEachVersionsRealLockOrder() throws Exception {
        for (int sdk = 31; sdk <= 36; sdk++) {
            Object manager = sdk <= 33 ? new OldManager() : new NewManager();
            var adapter = new LocationRegistrationAdapter(sdk);
            synchronized (adapter.lock(manager)) {
                assertTrue(adapter.snapshot(manager).isEmpty());
            }
        }
    }
}
