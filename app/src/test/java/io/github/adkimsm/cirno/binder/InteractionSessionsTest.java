package io.github.adkimsm.cirno.binder;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

public class InteractionSessionsTest {
    private final InteractionSessions sessions = new InteractionSessions();
    private final Object trust = new Object();

    public InteractionSessionsTest() { sessions.changeTrust(trust); }

    @Test public void exactTransportAndCurrentProcessInstanceAreRequired() {
        var host = host(42);
        var value = session(host);
        assertEquals(InteractionProtocol.READY, sessions.publish(trust, value, () -> true).status());
        assertSame(value, sessions.find(trust, value.token(), host));
        assertNull(sessions.find(trust, new Object(), host));
        assertNull(sessions.find(trust, value.token(), host(42)));
        assertNull(sessions.find(trust, value.token(), new InteractionSessions.Host(host.kind(),
                host.uid() + 1, host.pid(), host.process(), host.startSeq(), host.thread())));
        assertNull(sessions.find(trust, value.token(), new InteractionSessions.Host(host.kind(),
                host.uid(), host.pid(), host.process(), host.startSeq() + 1, host.thread())));
        assertNull(sessions.find(trust, value.token(), new InteractionSessions.Host(host.kind(),
                host.uid(), host.pid(), host.process(), host.startSeq(), new Object())));
    }

    @Test public void lateDeathCannotRemoveReplacement() {
        var host = host(42);
        var first = session(host);
        var second = session(host);
        sessions.publish(trust, first, () -> true);
        assertSame(first, sessions.publish(trust, second, () -> true).displaced());
        assertFalse(sessions.remove(first));
        assertSame(second, sessions.find(trust, second.token(), host));
        assertTrue(sessions.remove(second));
        assertNull(sessions.find(trust, second.token(), host));
    }

    @Test public void capabilityRefreshReusesOnlySameClientAndProcessInstance() {
        var host = host(42);
        var value = session(host);
        sessions.publish(trust, value, () -> true);
        assertSame(value, sessions.findClient(trust, host, 1));
        assertNull(sessions.findClient(trust, host, 2));
        assertNull(sessions.findClient(trust, host(42), 1));
        assertNull(sessions.findClient(new Object(), host, 1));
        sessions.remove(value);
        assertNull(sessions.findClient(trust, host, 1));
    }

    @Test public void changedTrustAndStopInvalidateInFlightHandshake() {
        var value = session(host(42));
        sessions.publish(trust, value, () -> true);
        var next = new Object();
        assertEquals(1, sessions.changeTrust(next).size());
        assertNull(sessions.find(trust, value.token(), value.host()));
        assertEquals(InteractionProtocol.NOT_READY, sessions.publish(trust, value, () -> true).status());
        assertEquals(InteractionProtocol.INVALID, sessions.publish(next, value, () -> false).status());
        assertEquals(InteractionProtocol.READY, sessions.publish(next, value, () -> true).status());
        assertSame(value, sessions.close().get(0));
        assertEquals(InteractionProtocol.NOT_READY, sessions.publish(next, value, () -> true).status());
        assertTrue(sessions.changeTrust(next).isEmpty());
    }

    @Test public void delayedOlderClientCannotReplaceNewerEpoch() {
        var host = host(42);
        var newest = new InteractionSessions.Session(new Object(), host, 10, () -> {});
        assertEquals(InteractionProtocol.READY, sessions.publish(trust, newest, () -> true).status());
        assertEquals(InteractionProtocol.INVALID, sessions.publish(trust, session(host), () -> true).status());
        assertSame(newest, sessions.find(trust, newest.token(), host));
        assertEquals(InteractionProtocol.READY, sessions.publish(trust, session(host(42)), () -> true).status());
    }

    @Test public void capacityDoesNotEvictLiveSessions() {
        var first = session(host(1));
        sessions.publish(trust, first, () -> true);
        for (int pid = 2; pid <= 32; pid++) {
            assertEquals(InteractionProtocol.READY,
                    sessions.publish(trust, session(host(pid)), () -> true).status());
        }
        assertEquals(InteractionProtocol.CAPACITY, sessions.publish(trust, session(host(33)), () -> true).status());
        assertSame(first, sessions.find(trust, first.token(), first.host()));
    }

    @Test public void fullSourceReportIsRequiredAndZeroRevokesReadiness() {
        var value = session(host(42));
        sessions.publish(trust, value, () -> true);
        assertFalse(sessions.systemUiReady());
        assertTrue(sessions.reportCapabilities(value, InteractionProtocol.NOTIFICATION_BODY));
        assertFalse(sessions.systemUiReady());
        assertTrue(sessions.reportCapabilities(value, InteractionProtocol.SYSTEM_UI_SOURCES));
        assertTrue(sessions.systemUiReady());
        assertTrue(sessions.reportCapabilities(value, 0));
        assertFalse(sessions.systemUiReady());
    }

    @Test public void replacementDeathAndTrustChangeRevokeSourceReport() {
        var host = host(42);
        var first = session(host);
        sessions.publish(trust, first, () -> true);
        sessions.reportCapabilities(first, InteractionProtocol.SYSTEM_UI_SOURCES);
        var next = session(host);
        sessions.publish(trust, next, () -> true);
        assertFalse(sessions.systemUiReady());
        assertFalse(sessions.reportCapabilities(first, InteractionProtocol.SYSTEM_UI_SOURCES));
        sessions.reportCapabilities(next, InteractionProtocol.SYSTEM_UI_SOURCES);
        assertFalse(sessions.remove(first));
        assertTrue(sessions.systemUiReady());
        sessions.remove(next);
        assertFalse(sessions.systemUiReady());
        sessions.publish(trust, next, () -> true);
        assertFalse(sessions.systemUiReady());
        sessions.reportCapabilities(next, InteractionProtocol.SYSTEM_UI_SOURCES);
        sessions.changeTrust(new Object());
        assertFalse(sessions.systemUiReady());
    }

    @Test public void resolverAndUnknownSourcesCannotClaimSystemUiReadiness() {
        var host = new InteractionSessions.Host(InteractionHost.LEGACY_RESOLVER, 1000, 42,
                new Object(), 1, new Object());
        var resolver = session(host);
        sessions.publish(trust, resolver, () -> true);
        assertFalse(sessions.reportCapabilities(resolver, InteractionProtocol.SYSTEM_UI_SOURCES));
        assertFalse(sessions.systemUiReady());
        var ui = session(host(43));
        sessions.publish(trust, ui, () -> true);
        assertFalse(sessions.reportCapabilities(ui, InteractionProtocol.SYSTEM_UI_SOURCES | InteractionProtocol.SHARE_SELECTION));
        assertFalse(sessions.systemUiReady());
    }

    @Test public void everyConnectedSystemUiMustReportAndClosedTableNeverBecomesReady() {
        var first = session(host(42));
        var second = session(host(43));
        sessions.publish(trust, first, () -> true);
        sessions.publish(trust, second, () -> true);
        sessions.reportCapabilities(first, InteractionProtocol.SYSTEM_UI_SOURCES);
        assertFalse(sessions.systemUiReady());
        sessions.reportCapabilities(second, InteractionProtocol.SYSTEM_UI_SOURCES);
        assertTrue(sessions.systemUiReady());
        sessions.close();
        assertFalse(sessions.reportCapabilities(first, InteractionProtocol.SYSTEM_UI_SOURCES));
        assertFalse(sessions.systemUiReady());
    }

    private static InteractionSessions.Host host(int pid) {
        return new InteractionSessions.Host(InteractionHost.SYSTEM_UI, 1000, pid, new Object(), 1, new Object());
    }

    private static InteractionSessions.Session session(InteractionSessions.Host host) {
        return new InteractionSessions.Session(new Object(), host, 1, () -> {});
    }
}
