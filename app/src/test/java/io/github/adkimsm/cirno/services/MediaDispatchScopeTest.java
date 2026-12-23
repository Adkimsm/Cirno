package io.github.adkimsm.cirno.services;

import org.junit.Test;

import static org.junit.Assert.*;

public class MediaDispatchScopeTest {
    private final MediaDispatchScope.Input input = new MediaDispatchScope.Input(
            10042, 123, 10, 20, 0, 85, 0, 4, 7);

    @Test
    public void associationRejectsWrongEventOldEpochAndExpiredInput() {
        assertTrue(input.matches(10, 20, 0, 85, 0, 4, 7, 5020));
        assertFalse(input.matches(10, 20, 0, 85, 0, 4, 7, 5021));
        assertFalse(input.matches(10, 20, 0, 85, 0, 4, 8, 20));
        assertFalse(input.matches(10, 20, 1, 85, 0, 4, 7, 20));
        assertFalse(input.matches(10, 20, 0, 85, 0, 5, 7, 20));
        assertFalse(input.matches(10, 20, 0, 85, 1, 4, 7, 20));
        assertFalse(input.matches(10, 20, 0, 85, 0, 4, 7, 19));
    }

    @Test
    public void nestedControlsShareOriginalSenderAndDeduplicateOnlySameTarget() {
        Object selected = new Object();
        try (MediaDispatchScope dispatch = MediaDispatchScope.dispatch(input)) {
            assertSame(input, dispatch.input());
            try (MediaDispatchScope outer = MediaDispatchScope.control()) {
                assertTrue(outer.claimTarget(selected));
                try (MediaDispatchScope inner = MediaDispatchScope.control()) {
                    assertSame(input, inner.input());
                    assertFalse(inner.claimTarget(selected));
                    assertTrue(inner.claimTarget(new Object()));
                }
                assertSame(outer, MediaDispatchScope.current());
            }
            assertSame(dispatch, MediaDispatchScope.current());
        }
        assertNull(MediaDispatchScope.current());
    }

    @Test
    public void nestedDispatchHasIndependentTargetSetAndRestoresOuter() {
        Object target = new Object();
        try (MediaDispatchScope outer = MediaDispatchScope.dispatch(input)) {
            assertTrue(outer.claimTarget(target));
            var second = new MediaDispatchScope.Input(10043, 124, 10, 21, 1, 85, 0, 4, 7);
            try (MediaDispatchScope inner = MediaDispatchScope.dispatch(second)) {
                assertSame(second, inner.input());
                assertTrue(inner.claimTarget(target));
            }
            assertSame(input, outer.input());
            assertFalse(outer.claimTarget(target));
        }
    }

    @Test
    public void originalFailureStillClearsScope() {
        RuntimeException original = new RuntimeException("original");
        try {
            try (MediaDispatchScope ignored = MediaDispatchScope.dispatch(input)) {
                throw original;
            }
        } catch (RuntimeException actual) {
            assertSame(original, actual);
        }
        assertNull(MediaDispatchScope.current());
    }

    @Test
    public void ordinaryControlsHaveNoHardwareEvidenceAndDoNotLeakAcrossCalls() {
        Object target = new Object();
        for (int i = 0; i < 2; i++) {
            try (MediaDispatchScope scope = MediaDispatchScope.control()) {
                assertNull(scope.input());
                assertTrue(scope.claimTarget(target));
                assertFalse(scope.claimTarget(null));
            }
            assertNull(MediaDispatchScope.current());
        }
    }

    @Test
    public void targetMatchingUsesObjectIdentityNotEquals() {
        try (MediaDispatchScope scope = MediaDispatchScope.control()) {
            assertTrue(scope.claimTarget(new String("same")));
            assertTrue(scope.claimTarget(new String("same")));
        }
    }

    @Test
    public void scopeDoesNotCrossThreads() throws InterruptedException {
        try (MediaDispatchScope ignored = MediaDispatchScope.dispatch(input)) {
            Throwable[] failure = new Throwable[1];
            Thread thread = new Thread(() -> {
                try {
                    assertNull(MediaDispatchScope.current());
                } catch (Throwable error) {
                    failure[0] = error;
                }
            });
            thread.start();
            thread.join();
            if (failure[0] != null)
                throw new AssertionError(failure[0]);
        }
    }

    @Test public void unreadableNestedDispatchCannotBorrowOuterHardwareEvidence() {
        Object target = new Object();
        try (var outer = MediaDispatchScope.dispatch(input, true)) {
            assertTrue(outer.hardware());
            try (var nested = MediaDispatchScope.dispatch(null, false)) {
                assertNull(nested.input());
                assertFalse(nested.hardware());
                try (var control = MediaDispatchScope.control()) {
                    assertFalse(control.hardware());
                    assertNull(control.input());
                    assertTrue(control.claimTarget(target));
                }
            }
            assertSame(outer, MediaDispatchScope.current());
            assertTrue(outer.claimTarget(target));
        }
    }
}
