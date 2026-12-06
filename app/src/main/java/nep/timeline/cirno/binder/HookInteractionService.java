package nep.timeline.cirno.binder;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.os.Binder;
import android.os.Build;
import android.os.Bundle;
import android.os.IBinder;
import android.os.IInterface;
import android.os.RemoteException;
import android.os.UserHandle;
import android.os.UserManager;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

import nep.timeline.cirno.BuildConfig;
import nep.timeline.cirno.log.Log;
import nep.timeline.cirno.reflect.CakeReflection;
import nep.timeline.cirno.services.ActivityManagerService;
import nep.timeline.cirno.services.BackgroundStartRuntime;
import nep.timeline.cirno.threads.Handlers;

/** Channel readiness is independent of source registration and of component enforcement. */
public final class HookInteractionService extends IHookInteractionService.Stub {
    private static final String USER_SWITCHED = "android.intent.action.USER_SWITCHED";
    private static final String USER_ADDED = "android.intent.action.USER_ADDED";
    private static final String USER_REMOVED = "android.intent.action.USER_REMOVED";
    private static volatile HookInteractionService active;

    // A fresh Binder per lifecycle is the primary epoch boundary. Use a boot-monotonic value for
    // the wire epoch as a new module class loader does not preserve Java static counters.
    private final long epoch = android.os.SystemClock.elapsedRealtimeNanos();
    private final long runtimeEpoch = BackgroundStartRuntime.currentEpoch();
    private final Context context;
    private final InteractionSessions sessions = new InteractionSessions();
    private volatile Trust trust;
    private volatile boolean stopped;

    private final BroadcastReceiver changes = new BroadcastReceiver() {
        @Override public void onReceive(Context ignored, Intent intent) {
            if (Intent.ACTION_UID_REMOVED.equals(intent.getAction())
                    && !hasTrustedUid(trust, intent.getIntExtra(Intent.EXTRA_UID, -1))) return;
            if (intent.getData() != null
                    && InteractionHost.fromPackage(intent.getData().getSchemeSpecificPart()) == null) return;
            reloadTrust();
        }
    };

    private HookInteractionService(Context context) { this.context = context; }

    /** Called on the existing Binder handler, outside framework locks. */
    public static void appendPublication(Context context, Bundle registration) {
        if (!BuildConfig.DEBUG || Build.VERSION.SDK_INT < 31 || Build.VERSION.SDK_INT > 36) return;
        HookInteractionService service = forPublication(context);
        if (service != null) {
            registration.putBinder(InteractionProtocol.BINDER_KEY, service);
            registration.putLong(InteractionProtocol.PUBLICATION_EPOCH, service.epoch);
        }
    }

    private static HookInteractionService forPublication(Context context) {
        HookInteractionService service;
        synchronized (HookInteractionService.class) {
            var state = BackgroundStartRuntime.currentState();
            if (state != BackgroundStartRuntime.State.INSTALLING && state != BackgroundStartRuntime.State.READY)
                return null;
            if (active != null) return active.isCurrent() ? active : null;
            service = new HookInteractionService(context);
            active = service;
        }
        try {
            service.observeChanges();
            service.reloadTrust();
        } catch (Throwable e) {
            service.stop();
            Log.w("Interaction channel is unavailable", e);
        }
        return service.isCurrent() ? service : null;
    }

    public static void stopForHotReload() {
        HookInteractionService service;
        synchronized (HookInteractionService.class) {
            service = active;
            active = null;
        }
        if (service != null) service.stop();
    }

    private void observeChanges() {
        IntentFilter packages = new IntentFilter();
        packages.addAction(Intent.ACTION_PACKAGE_ADDED);
        packages.addAction(Intent.ACTION_PACKAGE_REMOVED);
        packages.addAction(Intent.ACTION_PACKAGE_REPLACED);
        packages.addAction(Intent.ACTION_PACKAGE_CHANGED);
        packages.addDataScheme("package");
        IntentFilter users = new IntentFilter();
        users.addAction(USER_SWITCHED);
        users.addAction(USER_ADDED);
        users.addAction(USER_REMOVED);
        users.addAction(Intent.ACTION_UID_REMOVED);
        synchronized (this) {
            if (stopped) return;
            registerAllUsers(packages);
            registerAllUsers(users);
        }
    }

    private void registerAllUsers(IntentFilter filter) {
        UserHandle all = (UserHandle) CakeReflection.getStaticObjectField(UserHandle.class, "ALL");
        if (Build.VERSION.SDK_INT >= 33) {
            CakeReflection.callMethod(context, "registerReceiverAsUser", new Class<?>[] {
                    BroadcastReceiver.class, UserHandle.class, IntentFilter.class, String.class,
                    android.os.Handler.class, int.class
            }, changes, all, filter, null, Handlers.binder, Context.RECEIVER_NOT_EXPORTED);
        } else {
            CakeReflection.callMethod(context, "registerReceiverAsUser", new Class<?>[] {
                    BroadcastReceiver.class, UserHandle.class, IntentFilter.class, String.class,
                    android.os.Handler.class
            }, changes, all, filter, null, Handlers.binder);
        }
    }

    private void stop() {
        synchronized (this) {
            if (stopped) return;
            stopped = true;
            trust = null;
        }
        unlink(sessions.close());
        try {
            context.unregisterReceiver(changes);
        } catch (RuntimeException ignored) {
            // May have stopped before the receiver was installed.
        }
    }

    private void reloadTrust() {
        replaceTrust(null);
        try {
            UserManager userManager = context.getSystemService(UserManager.class);
            if (userManager == null) return;
            Object users = CakeReflection.callMethod(userManager, "getUserHandles", true);
            if (!(users instanceof List<?> handles)) return;
            Set<Installed> next = new HashSet<>();
            for (Object item : handles) {
                if (!(item instanceof UserHandle handle)) return;
                Context userContext = (Context) CakeReflection.callMethod(context, "createContextAsUser",
                        new Class<?>[] {UserHandle.class, int.class}, handle, 0);
                for (InteractionHost host : InteractionHost.values()) {
                    try {
                        ApplicationInfo app = host.installedIdentity(userContext);
                        if (app != null) next.add(new Installed(host, app.uid));
                    } catch (PackageManager.NameNotFoundException ignored) {
                        // For example, the legacy chooser is no longer declared on newer AOSP.
                    }
                }
            }
            replaceTrust(new Trust(Set.copyOf(next)));
        } catch (Throwable e) {
            Log.w("Interaction host snapshot is unavailable", e);
        }
    }

    private void replaceTrust(Trust next) {
        List<InteractionSessions.Session> old;
        synchronized (this) {
            if (stopped) return;
            old = sessions.changeTrust(next);
            trust = next;
        }
        unlink(old);
    }

    private static boolean hasTrustedUid(Trust snapshot, int uid) {
        if (snapshot == null) return false;
        for (InteractionHost host : InteractionHost.values()) {
            if (snapshot.hosts.contains(new Installed(host, uid))) return true;
        }
        return false;
    }

    private InteractionSessions.Host identify(Trust snapshot, int uid, int pid) {
        if (snapshot == null || pid <= 0 || pid == android.os.Process.myPid()) return null;
        try {
            Object ams = ActivityManagerService.getInstance();
            Object pids = ActivityManagerService.getPidsSelfLocked();
            if (ams == null || pids == null) return null;
            // Only the Binder endpoint does this lookup. The framework's dispatch hot paths will
            // use their own captured caller, not take AMS while holding another platform lock.
            synchronized (ams) {
                Object record;
                synchronized (pids) {
                    record = CakeReflection.callMethod(pids, "get", pid);
                }
                if (record == null || CakeReflection.getIntField(record, "uid") != uid
                        || CakeReflection.getIntField(record, "mPid") != pid) return null;
                ApplicationInfo app = (ApplicationInfo) CakeReflection.getObjectField(record, "info");
                if (app == null || app.uid != uid) return null;
                InteractionHost host = InteractionHost.fromPackage(app.packageName);
                if (host == null || !snapshot.hosts.contains(new Installed(host, uid)) || !host.matchesApp(app)
                        || !host.processName.equals(CakeReflection.getObjectField(record, "processName"))) return null;
                Object thread = CakeReflection.callMethod(record, "getThread");
                long startSeq = (long) CakeReflection.callMethod(record, "getStartSeq");
                if (!(thread instanceof IInterface appThread) || startSeq <= 0) return null;
                IBinder threadBinder = appThread.asBinder();
                if (threadBinder == null || !threadBinder.isBinderAlive()) return null;
                return new InteractionSessions.Host(host, uid, pid, record, startSeq, threadBinder);
            }
        } catch (Throwable ignored) {
            return null;
        }
    }

    @Override public Bundle handshake(int protocolVersion, long clientEpoch, IBinder deathToken) {
        var snapshot = trust;
        if (!isCurrent() || snapshot == null || protocolVersion != InteractionProtocol.VERSION)
            return reply(InteractionProtocol.NOT_READY);
        if (deathToken == null || deathToken instanceof Binder || clientEpoch <= 0)
            return reply(InteractionProtocol.INVALID);
        int uid = Binder.getCallingUid();
        int pid = Binder.getCallingPid();
        if (!hasTrustedUid(snapshot, uid)) return reply(InteractionProtocol.INVALID);
        InteractionSessions.Host host = identify(snapshot, uid, pid);
        if (host == null) return reply(InteractionProtocol.INVALID);
        IBinder thread = (IBinder) host.thread();

        AtomicBoolean died = new AtomicBoolean();
        InteractionSessions.Session[] reference = new InteractionSessions.Session[1];
        IBinder.DeathRecipient death = () -> {
            died.set(true);
            if (sessions.remove(reference[0])) unlink(reference[0]);
        };
        InteractionSessions.Session session = new InteractionSessions.Session(new Binder(), host,
                clientEpoch, () -> {
                    unlink(deathToken, death);
                    if (thread != deathToken) unlink(thread, death);
                });
        reference[0] = session;
        try {
            deathToken.linkToDeath(death, 0);
            if (thread != deathToken) thread.linkToDeath(death, 0);
        } catch (RemoteException | RuntimeException e) {
            unlink(session);
            return reply(InteractionProtocol.INVALID);
        }
        var result = sessions.publish(snapshot, session, () -> isCurrent() && !died.get());
        // A death may race between linkToDeath and publication. Only the exact entry is removed.
        if (died.get() && sessions.remove(session)) unlink(session);
        if (result.displaced() != null) unlink(result.displaced());
        Bundle response = reply(result.status());
        if (result.status() == InteractionProtocol.READY) {
            response.putBinder(InteractionProtocol.SESSION, (IBinder) session.token());
        } else {
            unlink(session);
        }
        return response;
    }

    @Override public Bundle prepare(IBinder session, Bundle request) {
        var snapshot = trust;
        if (!isCurrent() || snapshot == null) return reply(InteractionProtocol.NOT_READY);
        int uid = Binder.getCallingUid();
        if (session == null || request == null || !hasTrustedUid(snapshot, uid)
                || sessions.find(snapshot, session, identify(snapshot, uid, Binder.getCallingPid())) == null)
            return reply(InteractionProtocol.INVALID);
        // No source has been wired yet. Do not read arbitrary parcelables or start thaw work.
        return reply(InteractionProtocol.NOT_READY);
    }

    @Override public void finish(IBinder session, IBinder operation, int outcome) {
        // This version has no enabled preparation sources and no outstanding operations.
    }

    private Bundle reply(int status) {
        Bundle result = new Bundle();
        result.putInt(InteractionProtocol.STATUS, status);
        result.putLong(InteractionProtocol.SERVER_EPOCH, epoch);
        result.putInt(InteractionProtocol.PROTOCOL_VERSION, InteractionProtocol.VERSION);
        result.putInt(InteractionProtocol.CAPABILITIES, 0);
        return result;
    }

    private static void unlink(List<InteractionSessions.Session> old) {
        for (var session : old) unlink(session);
    }

    private static void unlink(InteractionSessions.Session session) {
        session.unlink().run();
    }

    private static void unlink(IBinder binder, IBinder.DeathRecipient death) {
        try {
            binder.unlinkToDeath(death, 0);
        } catch (RuntimeException ignored) {
            // A delivered death notification already removed the platform registration.
        }
    }

    private boolean isCurrent() {
        return !stopped && runtimeEpoch == BackgroundStartRuntime.currentEpoch();
    }

    private record Installed(InteractionHost host, int uid) {}
    private record Trust(Set<Installed> hosts) {}
}
