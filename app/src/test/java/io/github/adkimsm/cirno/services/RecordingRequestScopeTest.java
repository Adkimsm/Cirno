package io.github.adkimsm.cirno.services;

import org.junit.Test;
import java.util.concurrent.atomic.AtomicReference;
import static org.junit.Assert.*;

public class RecordingRequestScopeTest {
    @Test public void nestedScopesRestoreAndClear() {
        assertNull(RecordingRequestScope.current());
        try (var outer = new RecordingRequestScope(null, 1, 0, 7)) {
            assertSame(outer, RecordingRequestScope.current());
            try (var inner = new RecordingRequestScope(null, 2, 1, 7)) {
                assertSame(inner, RecordingRequestScope.current());
            }
            assertSame(outer, RecordingRequestScope.current());
        }
        assertNull(RecordingRequestScope.current());
    }

    @Test public void scopeDoesNotAuthorizeDifferentThread() throws Exception {
        var observed = new AtomicReference<RecordingRequestScope>();
        try (var scope = new RecordingRequestScope(null, 1, 0, 7)) {
            Thread thread = new Thread(() -> observed.set(RecordingRequestScope.current()));
            thread.start(); thread.join();
            assertNull(observed.get());
            assertSame(scope, RecordingRequestScope.current());
        }
    }

    @Test public void originalExceptionStillClosesScope() {
        try {
            try (var scope = new RecordingRequestScope(null, 1, 0, 7)) {
                throw new IllegalStateException("platform");
            }
        } catch (IllegalStateException expected) { }
        assertNull(RecordingRequestScope.current());
    }

    @Test public void riidReuseStillRequiresExactRegistrationIdentityAndGeneration() {
        Object identity = new Object();
        try (var scope = new RecordingRequestScope(null, 1, 0, 7, identity)) {
            assertTrue(RecordingIndex.requestMatches(scope, identity, 1, 7));
            assertFalse(RecordingIndex.requestMatches(scope, new Object(), 1, 7));
            assertFalse(RecordingIndex.requestMatches(scope, identity, 2, 7));
            assertFalse(RecordingIndex.requestMatches(scope, identity, 1, 8));
            assertFalse(RecordingIndex.requestMatches(null, identity, 1, 7));
        }
    }
}
