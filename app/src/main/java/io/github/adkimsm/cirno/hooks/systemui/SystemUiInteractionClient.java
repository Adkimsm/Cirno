package io.github.adkimsm.cirno.hooks.systemui;

import android.content.Context;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import android.os.IBinder;
import android.os.Handler;
import android.os.Looper;
import android.os.RemoteException;
import android.os.SystemClock;

import io.github.adkimsm.cirno.binder.IHookInteractionService;
import io.github.adkimsm.cirno.binder.InteractionProtocol;
import io.github.adkimsm.cirno.framework.HookAuditStore;

/** SystemUI has one server session, shared by notification and tile sources. */
public final class SystemUiInteractionClient {
    public record Connection(IHookInteractionService api, IBinder token, long epoch, int capabilities) {}
    private static final Uri PROVIDER = Uri.parse("content://io.github.adkimsm.cirno.binder");
    private static final long EPOCH = SystemClock.elapsedRealtimeNanos();
    private static final IBinder DEATH = new Binder();
    // Keep the last handshake so stop() can revoke source readiness.
    private static Connection readinessConnection;
    private static boolean stopped;
    private static int installedSources;
    private static Handler primer;
    private static Runnable pendingPrime;

    public static synchronized void start() { stopped = false; }

    public static synchronized void setInstalledSources(int sources) {
        installedSources = sources;
    }

    /** Establishes the source report during host startup, before the first user operation. */
    public static synchronized void prime() {
        if (stopped) return;
        if (primer == null) primer = new Handler(Looper.getMainLooper());
        if (pendingPrime != null) primer.removeCallbacks(pendingPrime);
        pendingPrime = new Runnable() {
            private int attempts;
            @Override public void run() {
                synchronized (SystemUiInteractionClient.class) {
                    if (stopped || pendingPrime != this) return;
                    if (primeOnce() || ++attempts >= 10) pendingPrime = null;
                    else primer.postDelayed(this, 2_000L);
                }
            }
        };
        primer.post(pendingPrime);
    }

    private static boolean primeOnce() {
        try {
            Class<?> thread = Class.forName("android.app.ActivityThread");
            Object application = thread.getMethod("currentApplication").invoke(null);
            if (application instanceof Context context && connect(context, 0) != null) {
                android.util.Log.i("Cirno.Interaction", "SystemUI source handshake ready: sources=" + installedSources);
                return true;
            }
        } catch (Throwable error) {
            android.util.Log.w("Cirno.Interaction", "SystemUI source handshake unavailable", error);
        }
        // Startup may precede publication or Application creation. Only the handshake is retried.
        return false;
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
                    || hello.getInt(InteractionProtocol.PROTOCOL_VERSION, -1) != InteractionProtocol.VERSION) {
                android.util.Log.w("Cirno.Interaction", "SystemUI handshake rejected: status="
                        + (hello == null ? -1 : hello.getInt(InteractionProtocol.STATUS, -1)));
                return null;
            }
            IBinder token = hello.getBinder(InteractionProtocol.SESSION);
            if (token == null) return null;
            current = new Connection(api, token, hello.getLong(InteractionProtocol.SERVER_EPOCH),
                    hello.getInt(InteractionProtocol.CAPABILITIES));
            readinessConnection = current;
            Bundle reported = api.reportCapabilities(token, installedSources);
            if (reported == null || reported.getInt(InteractionProtocol.STATUS, -1) != InteractionProtocol.READY
                    || reported.getLong(InteractionProtocol.SERVER_EPOCH) != hello.getLong(InteractionProtocol.SERVER_EPOCH)) return null;
            flushHookAuditQuietly(api, token);
        }
        return (current.capabilities() & capability) == capability ? current : null;
    }

    private static void flushHookAuditQuietly(IHookInteractionService api, IBinder token) {
        HookAuditStore.PendingBatch batch = HookAuditStore.peekPendingForSystemUi();
        if (batch == null) return;
        try {
            if (InteractionProtocol.reportHookAudit(api, token, batch.payload, batch.append)) {
                HookAuditStore.ackPendingForSystemUi(batch);
            }
        } catch (Throwable ignored) {
            // Audit flushing must never disrupt SystemUI interaction handshakes.
        }
    }

    public static synchronized void stop() {
        stopped = true;
        if (pendingPrime != null) primer.removeCallbacks(pendingPrime);
        pendingPrime = null;
        installedSources = 0;
        Connection old = readinessConnection;
        readinessConnection = null;
        if (old != null) try { old.api().reportCapabilities(old.token(), 0); }
        catch (RemoteException | RuntimeException ignored) { /* server death/epoch also revokes readiness */ }
    }
    private SystemUiInteractionClient() {}
}
