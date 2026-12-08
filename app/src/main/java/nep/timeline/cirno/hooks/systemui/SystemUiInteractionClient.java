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
    private static boolean stopped;

    public static synchronized void start() { stopped = false; }

    public static synchronized Connection connect(Context context, int capability) throws RemoteException {
        if (stopped) return null;
        Connection current = connection;
        if (current == null || !current.api().asBinder().isBinderAlive()
                || (current.capabilities() & capability) != capability) {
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
            connection = current;
        }
        return (current.capabilities() & capability) == capability ? current : null;
    }

    public static synchronized void invalidate(Connection expected) { if (connection == expected) connection = null; }
    public static synchronized void stop() { stopped = true; connection = null; }
    private SystemUiInteractionClient() {}
}
