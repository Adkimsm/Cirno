package nep.timeline.cirno.hooks.systemui;

import android.content.Context;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import android.os.IBinder;
import android.os.RemoteException;
import android.os.SystemClock;

import nep.timeline.cirno.binder.IHookInteractionService;
import nep.timeline.cirno.binder.InteractionProtocol;

/** SystemUI has one server session, shared by notification and tile sources. */
public final class SystemUiInteractionClient {
    public record Connection(IHookInteractionService api, IBinder token, long epoch, int capabilities) {}
    private static final Uri PROVIDER = Uri.parse("content://nep.timeline.cirno.binder");
    private static final long EPOCH = SystemClock.elapsedRealtimeNanos();
    private static final IBinder DEATH = new Binder();
    private static Connection connection;
    // Operation invalidation must not discard the session used to revoke source readiness.
    private static Connection readinessConnection;
    private static boolean stopped;
    private static int installedSources;

    public static synchronized void start() { stopped = false; }

    public static synchronized void setInstalledSources(int sources) {
        if (installedSources != sources) connection = null;
        installedSources = sources;
    }

    /** Establishes the source report during host startup, before the first user operation. */
    public static void prime() {
        try {
            Class<?> thread = Class.forName("android.app.ActivityThread");
            Object application = thread.getMethod("currentApplication").invoke(null);
            if (application instanceof Context context) connect(context, 0);
        } catch (Throwable ignored) {
            // The first concrete interaction retries the same handshake; no operation is replayed.
        }
    }

    public static synchronized Connection connect(Context context, int capability) throws RemoteException {
        if (stopped) return null;
        // A live Binder does not prove that its session survived a trust/package change.
        // Refresh the same-client handshake before each operation, never retry a send.
        Connection current;
        {
            Bundle lookup = context.getContentResolver().call(PROVIDER, InteractionProtocol.GET_METHOD, null, null);
            if (lookup == null) return null;
            var api = IHookInteractionService.Stub.asInterface(lookup.getBinder(InteractionProtocol.BINDER_KEY));
            if (api == null) return null;
            Bundle hello = api.handshake(InteractionProtocol.VERSION, EPOCH, DEATH);
            if (hello == null || hello.getInt(InteractionProtocol.STATUS, -1) != InteractionProtocol.READY
                    || hello.getInt(InteractionProtocol.PROTOCOL_VERSION, -1) != InteractionProtocol.VERSION) return null;
            IBinder token = hello.getBinder(InteractionProtocol.SESSION);
            if (token == null) return null;
            current = new Connection(api, token, hello.getLong(InteractionProtocol.SERVER_EPOCH),
                    hello.getInt(InteractionProtocol.CAPABILITIES));
            readinessConnection = current;
            Bundle reported = api.reportCapabilities(token, installedSources);
            if (reported == null || reported.getInt(InteractionProtocol.STATUS, -1) != InteractionProtocol.READY
                    || reported.getLong(InteractionProtocol.SERVER_EPOCH) != hello.getLong(InteractionProtocol.SERVER_EPOCH)) return null;
            connection = current;
        }
        return (current.capabilities() & capability) == capability ? current : null;
    }

    public static synchronized void invalidate(Connection expected) { if (connection == expected) connection = null; }
    public static synchronized void stop() {
        stopped = true;
        installedSources = 0;
        Connection old = readinessConnection;
        connection = null;
        readinessConnection = null;
        if (old != null) try { old.api().reportCapabilities(old.token(), 0); }
        catch (RemoteException | RuntimeException ignored) { /* server death/epoch also revokes readiness */ }
    }
    private SystemUiInteractionClient() {}
}
