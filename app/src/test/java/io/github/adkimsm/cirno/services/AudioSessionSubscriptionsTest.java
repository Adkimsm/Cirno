package io.github.adkimsm.cirno.services;

import android.content.ComponentName;
import android.media.session.MediaSessionManager.OnActiveSessionsChangedListener;
import android.os.Handler;
import android.os.UserHandle;

import org.junit.Test;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executor;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class AudioSessionSubscriptionsTest {
    private final AudioSessionSubscriptions index = new AudioSessionSubscriptions();
    private final Object controllerA = new Object();
    private final Object controllerB = new Object();
    private final Object callbackA = new Object();
    private final Object callbackB = new Object();

    private static class FrameworkManager {
        public void addOnActiveSessionsChangedListener(OnActiveSessionsChangedListener listener,
                ComponentName component, Handler handler) {}

        public void addOnActiveSessionsChangedListener(ComponentName component, UserHandle user,
                Executor executor, OnActiveSessionsChangedListener listener) {}
    }

    @Test
    public void selectsCrossUserOverloadOnAndroid12Through17() throws Exception {
        assertEquals(FrameworkManager.class.getDeclaredMethod("addOnActiveSessionsChangedListener",
                ComponentName.class, UserHandle.class, Executor.class,
                OnActiveSessionsChangedListener.class),
                AudioPlaybackEvidence.findActiveSessionsListenerMethod(FrameworkManager.class));
    }

    @Test
    public void startupAndReloadAcceptSubscriptionsWithTheLiveListenerGeneration() throws Exception {
        var field = AudioPlaybackEvidence.class.getDeclaredField("SESSION_SUBSCRIPTIONS");
        field.setAccessible(true);
        var live = (AudioSessionSubscriptions) field.get(null);
        var key = new AudioSessionSubscriptions.Key(0, "usb");
        long previous = -1;
        for (int i = 0; i < 2; i++) {
            AudioPlaybackEvidence.start();
            try {
                long generation = AudioPlaybackEvidence.lifecycleGeneration();
                assertTrue(generation > previous);
                assertTrue(live.reserve(key, controllerA, callbackA, "music", generation));
                assertEquals(AudioSessionSubscriptions.Completion.ACCEPTED,
                        live.complete(key, generation, controllerA));
                assertTrue(live.ownsCallback(key, generation, callbackA));
                previous = generation;
            } finally {
                AudioPlaybackEvidence.stopForHotReload();
            }
            assertFalse(live.isRegistered(key));
        }
    }

    @Test
    public void reboundTokenRejectsLateStateAndDestroyCallbacksWithinSameGeneration() {
        var key = new AudioSessionSubscriptions.Key(0, "usb");
        long gen = index.generation();
        assertTrue(index.reserve(key, controllerA, callbackA, "music", gen));
        index.complete(key, gen, controllerA);
        index.removePackage(0, "music");
        assertTrue(index.reserve(key, controllerA, callbackB, "music", gen));
        index.complete(key, gen, controllerA);
        assertFalse(index.ownsCallback(key, gen, callbackA));
        assertTrue(index.ownsCallback(key, gen, callbackB));
    }

    @Test
    public void sameTokenReusesOneSlotAndDifferentUsersAreIsolated() {
        AudioSessionSubscriptions.Key key = new AudioSessionSubscriptions.Key(0, "token-1");
        long gen = index.generation();
        assertTrue(index.reserve(key, controllerA, callbackA, "music", gen));
        assertFalse(index.reserve(key, controllerB, callbackB, "music", gen));
        assertEquals(AudioSessionSubscriptions.Completion.ACCEPTED,
                index.complete(key, gen, controllerA));
        assertFalse(index.reserve(key, controllerB, callbackB, "music", gen));

        AudioSessionSubscriptions.Key otherUser =
                new AudioSessionSubscriptions.Key(10, "token-1");
        assertTrue(index.reserve(otherUser, controllerB, callbackB, "music", gen));
        assertEquals(AudioSessionSubscriptions.Completion.ACCEPTED,
                index.complete(otherUser, gen, controllerB));

        AudioSessionSubscriptions.Diff diff = index.diffUser(0, Map.of("token-1", controllerB),
                Set.of());
        assertTrue(diff.removed.isEmpty());
        assertTrue(diff.added.isEmpty());
        assertTrue(index.isCurrent(key, gen));
        assertTrue(index.isCurrent(otherUser, gen));

        AudioSessionSubscriptions.Diff removedUser = index.diffUser(0, Map.of(), Set.of());
        assertEquals(1, removedUser.removed.size());
        assertEquals(controllerA, removedUser.removed.get(0).controller);
        assertFalse(index.isRegistered(key));
        assertTrue(index.isRegistered(otherUser));
    }

    @Test
    public void staleGenerationCannotDeleteNewSlotOrAcceptEvents() {
        AudioSessionSubscriptions.Key key = new AudioSessionSubscriptions.Key(0, "token-1");
        long oldGen = index.generation();
        assertTrue(index.reserve(key, controllerA, callbackA, "music", oldGen));
        index.reset();
        long newGen = index.generation();
        assertTrue(index.reserve(key, controllerB, callbackB, "music", newGen));
        assertEquals(AudioSessionSubscriptions.Completion.ACCEPTED,
                index.complete(key, newGen, controllerB));

        assertEquals(AudioSessionSubscriptions.Completion.STALE_UNBIND,
                index.complete(key, oldGen, controllerA));
        assertTrue(index.isCurrent(key, newGen));
        assertFalse(index.isCurrent(key, oldGen));
        assertNull(index.destroy(key, oldGen, controllerA));
        assertTrue(index.isCurrent(key, newGen));
        assertEquals(1, index.size());
    }

    @Test
    public void lateEventAfterDestroyIsInvalidAndBoundsHoldForManySessions() {
        AudioSessionSubscriptions.Key key = new AudioSessionSubscriptions.Key(0, "token-1");
        long gen = index.generation();
        assertTrue(index.reserve(key, controllerA, callbackA, "music", gen));
        index.complete(key, gen, controllerA);
        assertNotNull(index.destroy(key, gen, controllerA));
        assertFalse(index.isCurrent(key, gen));
        assertNull(index.destroy(key, gen, controllerA));

        for (int i = 0; i < 10_000; i++) {
            Object token = "t" + (i % 300);
            AudioSessionSubscriptions.Key current =
                    new AudioSessionSubscriptions.Key(0, token);
            if (index.isRegistered(current)) {
                index.destroy(current, gen, null);
            } else {
                index.reserve(current, controllerA, callbackA, "music", gen);
                index.complete(current, gen, controllerA);
            }
            assertTrue(index.size() <= AudioSessionSubscriptions.MAX_SESSIONS);
        }
        index.reset();
        assertEquals(0, index.size());
        assertTrue(index.allRegistrations().isEmpty());
    }

    @Test
    public void diffReportsAddedChangedAndRemovedPackages() {
        long gen = index.generation();
        Map<Object, Object> first = new LinkedHashMap<>();
        first.put("t1", controllerA);
        AudioSessionSubscriptions.Diff initial = index.diffUser(0, first, Set.of());
        assertEquals(Set.of("t1"), initial.added.keySet());
        index.reserve(new AudioSessionSubscriptions.Key(0, "t1"), controllerA, callbackA,
                "music", gen);
        index.complete(new AudioSessionSubscriptions.Key(0, "t1"), gen, controllerA);

        Map<Object, Object> second = new LinkedHashMap<>();
        second.put("t1", controllerA);
        second.put("t2", controllerB);
        AudioSessionSubscriptions.Diff changed = index.diffUser(0, second, Set.of("t1"));
        assertEquals(Set.of("t2"), changed.added.keySet());
        assertEquals(Set.of("t1"), Set.copyOf(changed.changedTokens));
        assertTrue(changed.removed.isEmpty());
    }

    @Test
    public void packageCleanupOnlyRemovesThatUsersPackage() {
        long gen = index.generation();
        AudioSessionSubscriptions.Key own = new AudioSessionSubscriptions.Key(0, "t1");
        AudioSessionSubscriptions.Key otherPackage = new AudioSessionSubscriptions.Key(0, "t2");
        AudioSessionSubscriptions.Key otherUser = new AudioSessionSubscriptions.Key(10, "t1");
        assertTrue(index.reserve(own, controllerA, callbackA, "music", gen));
        index.complete(own, gen, controllerA);
        assertTrue(index.reserve(otherPackage, controllerA, callbackA, "video", gen));
        index.complete(otherPackage, gen, controllerA);
        assertTrue(index.reserve(otherUser, controllerB, callbackB, "music", gen));
        index.complete(otherUser, gen, controllerB);

        var removed = index.removePackage(0, "music");
        assertEquals(1, removed.size());
        assertEquals(controllerA, removed.get(0).controller);
        assertFalse(index.isRegistered(own));
        assertTrue(index.isRegistered(otherPackage));
        assertTrue(index.isRegistered(otherUser));
        assertTrue(index.removePackage(0, "missing").isEmpty());
    }
}
