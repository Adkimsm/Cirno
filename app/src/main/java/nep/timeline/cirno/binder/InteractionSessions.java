package nep.timeline.cirno.binder;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;

/** In-process table; tokens are compared by identity and never accepted on a different transport. */
final class InteractionSessions {
    private static final int CAPACITY = 32;
    private final Map<Integer, Session> byPid = new HashMap<>();
    private Object trustSnapshot;
    private boolean closed;

    record Host(InteractionHost kind, int uid, int pid, Object process, long startSeq, Object thread) {
        boolean matches(Host other) {
            return other != null && kind == other.kind && uid == other.uid && pid == other.pid
                    && process == other.process && startSeq == other.startSeq && thread == other.thread;
        }
    }

    record Session(Object token, Host host, long clientEpoch, Runnable unlink) {}
    record Publish(int status, Session displaced) {}

    synchronized List<Session> changeTrust(Object snapshot) {
        if (closed) return List.of();
        trustSnapshot = snapshot;
        return drain();
    }

    synchronized List<Session> close() {
        closed = true;
        trustSnapshot = null;
        return drain();
    }

    synchronized Publish publish(Object snapshot, Session session, BooleanSupplier alive) {
        if (closed || snapshot == null || snapshot != trustSnapshot)
            return new Publish(InteractionProtocol.NOT_READY, null);
        if (!alive.getAsBoolean()) return new Publish(InteractionProtocol.INVALID, null);
        int pid = session.host.pid;
        Session previous = byPid.get(pid);
        if (previous == null && byPid.size() >= CAPACITY)
            return new Publish(InteractionProtocol.CAPACITY, null);
        if (previous != null && previous.host.matches(session.host) && previous.clientEpoch > session.clientEpoch)
            return new Publish(InteractionProtocol.INVALID, null);
        return new Publish(InteractionProtocol.READY, byPid.put(pid, session));
    }

    synchronized Session find(Object snapshot, Object token, Host host) {
        if (closed || host == null || snapshot == null || snapshot != trustSnapshot) return null;
        Session session = byPid.get(host.pid);
        return session != null && session.token == token && session.host.matches(host) ? session : null;
    }

    synchronized Session findClient(Object snapshot, Host host, long clientEpoch) {
        if (closed || host == null || snapshot == null || snapshot != trustSnapshot) return null;
        Session session = byPid.get(host.pid);
        return session != null && session.clientEpoch == clientEpoch && session.host.matches(host) ? session : null;
    }

    synchronized boolean isCurrent(Session session) {
        return !closed && byPid.get(session.host.pid) == session;
    }

    synchronized boolean remove(Session session) {
        int pid = session.host.pid;
        if (byPid.get(pid) != session) return false;
        byPid.remove(pid);
        return true;
    }

    private List<Session> drain() {
        List<Session> result = new ArrayList<>(byPid.values());
        byPid.clear();
        return result;
    }
}
