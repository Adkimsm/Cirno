package nep.timeline.cirno.binder;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ActivityInfo;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.os.Binder;
import android.os.Build;
import android.os.Bundle;
import android.os.IBinder;
import android.os.IInterface;
import android.os.RemoteException;
import android.os.SystemClock;
import android.os.UserHandle;
import android.os.UserManager;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

import nep.timeline.cirno.BuildConfig;
import nep.timeline.cirno.log.Log;
import nep.timeline.cirno.master.AndroidHooks;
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
    private final InteractionOperations operations = new InteractionOperations();
    private volatile NotificationInteraction notifications;
    private volatile Trust trust;
    private volatile boolean stopped;
    private long packageRevision;

    private final BroadcastReceiver changes = new BroadcastReceiver() {
        @Override public void onReceive(Context ignored, Intent intent) {
            if (intent.getData() != null) synchronized (HookInteractionService.this) {
                ++packageRevision;
                operations.clear();
            }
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
            try {
                service.notifications = NotificationInteraction.connect(ActivityManagerService.getInstance().getClass().getClassLoader());
            } catch (Throwable ignored) {
                Log.w("Notification interaction source unavailable");
            }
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
        operations.clear();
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
            operations.clear();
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
            if (sessions.remove(reference[0])) {
                operations.invalidate(reference[0]);
                unlink(reference[0]);
            }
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
        if (result.displaced() != null) {
            operations.invalidate(result.displaced());
            unlink(result.displaced());
        }
        Bundle response = reply(result.status());
        if (result.status() == InteractionProtocol.READY) {
            response.putBinder(InteractionProtocol.SESSION, (IBinder) session.token());
        } else {
            unlink(session);
        }
        return response;
    }

    @Override public Bundle prepare(IBinder session, Bundle request) {
        long deadline = SystemClock.elapsedRealtime() + 1_500L;
        var snapshot = trust;
        if (!isCurrent() || snapshot == null) return reply(InteractionProtocol.NOT_READY);
        int uid = Binder.getCallingUid();
        int pid = Binder.getCallingPid();
        if (session == null || request == null || !hasTrustedUid(snapshot, uid))
            return reply(InteractionProtocol.INVALID);
        var owner = sessions.find(snapshot, session, identify(snapshot, uid, pid));
        if (owner == null || owner.host().kind() != InteractionHost.SYSTEM_UI) return reply(InteractionProtocol.INVALID);
        var source = notifications;
        if (source == null || !AndroidHooks.canTrackNotificationActivity()) return reply(InteractionProtocol.NOT_READY);
        long preparedRevision;
        synchronized (this) { preparedRevision = packageRevision; }
        Runnable cancel = null;
        try {
            int kind = request.getInt(InteractionProtocol.SOURCE, -1);
            if (kind != InteractionProtocol.NOTIFICATION_BODY && kind != InteractionProtocol.NOTIFICATION_ACTION
                    && kind != InteractionProtocol.NOTIFICATION_REMOTE_VIEW)
                return reply(InteractionProtocol.NOT_READY);
            String key = request.getString(InteractionProtocol.NOTIFICATION_KEY);
            int user = request.getInt(InteractionProtocol.USER_ID, -1);
            IBinder sender = request.getBinder(InteractionProtocol.PENDING_INTENT);
            if (key == null || key.isEmpty() || user < 0 || !(sender instanceof Binder))
                return reply(InteractionProtocol.INVALID);
            long identity = Binder.clearCallingIdentity();
            try {
                Intent fillIn = (Intent) request.getParcelable(InteractionProtocol.FILL_IN);
                var candidate = source.resolve(kind, request.getInt(InteractionProtocol.ACTION_INDEX, -1), key,
                        request.getLong(InteractionProtocol.POST_TIME), user, sender,
                        pid, fillIn, request.getString(InteractionProtocol.RESOLVED_TYPE),
                        request.getInt(InteractionProtocol.LAUNCH_FLAGS));
                if (candidate == null) return reply(InteractionProtocol.INVALID);
                var recovery = InteractionRecovery.prepare(candidate.target(), runtimeEpoch, deadline);
                if (recovery.status() != InteractionProtocol.READY) return reply(recovery.status());
                cancel = recovery.cancel();
                if (source.ifCurrent(candidate.revision(), sender, () -> Boolean.TRUE) == null)
                    return reply(InteractionProtocol.INVALID);
                var token = new Binder();
                InteractionOperations.Prepared prepared;
                synchronized (this) {
                    long now = SystemClock.elapsedRealtime();
                    if (now >= deadline) return reply(InteractionProtocol.TIMEOUT);
                    if (!isCurrent() || trust != snapshot || packageRevision != preparedRevision || !sessions.isCurrent(owner)
                            || !recovery.current().getAsBoolean())
                        return reply(InteractionProtocol.NOT_READY);
                    prepared = operations.publish(token, owner, sender, candidate.revision(),
                            List.of(candidate.target()), recovery.current(), cancel, now);
                    if (prepared == null) return reply(InteractionProtocol.CAPACITY);
                    if (!sessions.isCurrent(owner)) {
                        operations.cancel(token, owner);
                        return reply(InteractionProtocol.NOT_READY);
                    }
                    cancel = null;
                }
                Handlers.binder.postDelayed(() -> operations.expire(SystemClock.elapsedRealtime()),
                        InteractionOperations.CLAIM_WINDOW_MS);
                var response = reply(InteractionProtocol.READY);
                response.putBinder(InteractionProtocol.OPERATION, token);
                response.putLong(InteractionProtocol.EXPIRES_AT, prepared.expiresAt());
                response.putString(InteractionProtocol.TARGET_PACKAGE, candidate.target().packageName());
                response.putString(InteractionProtocol.TARGET_CLASS, candidate.target().className());
                return response;
            } finally {
                Binder.restoreCallingIdentity(identity);
            }
        } catch (Throwable ignored) {
            return reply(InteractionProtocol.INVALID);
        } finally {
            if (cancel != null) cancel.run();
        }
    }

    @Override public void finish(IBinder session, IBinder operation, int outcome) {
        var snapshot = trust;
        int uid = Binder.getCallingUid();
        if (!isCurrent() || session == null || operation == null || !hasTrustedUid(snapshot, uid)) return;
        var owner = sessions.find(snapshot, session, identify(snapshot, uid, Binder.getCallingPid()));
        if (owner != null) operations.cancel(operation, owner);
    }

    public static DispatchAuthorization claimNotification(IBinder token, IBinder sender, int uid, int pid,
            Intent fillIn, String resolvedType, int flags, boolean remoteViewTransport) {
        var service = active;
        if (service == null || !service.isCurrent() || service.notifications == null
                || !AndroidHooks.canTrackNotificationActivity()) return null;
        var snapshot = service.trust;
        if (!hasTrustedUid(snapshot, uid)) return null;
        if (!service.operations.hasTransport(token, sender, uid, pid, SystemClock.elapsedRealtime())) return null;
        var host = service.identify(snapshot, uid, pid);
        var candidate = service.operations.candidate(token, host, sender, SystemClock.elapsedRealtime());
        if (candidate == null || !service.sessions.isCurrent(candidate.session())
                || !candidate.current().getAsBoolean()) return null;
        var revision = (NotificationInteraction.Revision) candidate.revision();
        if (remoteViewTransport == (revision.source() == InteractionProtocol.NOTIFICATION_BODY)) return null;
        if (!revision.matchesSend(fillIn, resolvedType, flags)) return null;
        var claim = service.notifications.ifCurrent(revision, sender,
                () -> service.operations.claim(candidate, SystemClock.elapsedRealtime()));
        return claim == null ? null : new DispatchAuthorization(service, claim, revision);
    }

    public static final class DispatchAuthorization {
        private final HookInteractionService service;
        private final InteractionOperations.Claim claim;
        private final NotificationInteraction.Revision revision;
        private boolean delivered;

        private DispatchAuthorization(HookInteractionService service, InteractionOperations.Claim claim,
                NotificationInteraction.Revision revision) {
            this.service = service;
            this.claim = claim;
            this.revision = revision;
        }

        public boolean takeActivity(ActivityInfo info, Intent intent) {
            return service.isCurrent() && service.sessions.isCurrent(claim.prepared().session())
                    && claim.prepared().current().getAsBoolean()
                    && intent != null && revision.resolvedIntent().filterEquals(intent)
                    && claim.take(NotificationInteraction.target(info), SystemClock.elapsedRealtime());
        }

        public boolean matchesActivity(ActivityInfo info, Intent intent) {
            return service.isCurrent() && service.sessions.isCurrent(claim.prepared().session())
                    && intent != null && revision.resolvedIntent().filterEquals(intent)
                    && claim.matchesTaken(NotificationInteraction.target(info), SystemClock.elapsedRealtime());
        }

        public void deliveredActivity() { delivered = true; }

        public void finish(boolean success) { claim.finish(success && delivered); }
    }

    private Bundle reply(int status) {
        Bundle result = new Bundle();
        result.putInt(InteractionProtocol.STATUS, status);
        result.putLong(InteractionProtocol.SERVER_EPOCH, epoch);
        result.putInt(InteractionProtocol.PROTOCOL_VERSION, InteractionProtocol.VERSION);
        result.putInt(InteractionProtocol.CAPABILITIES, notifications != null && AndroidHooks.canTrackNotificationActivity()
                ? InteractionProtocol.NOTIFICATION_BODY | InteractionProtocol.NOTIFICATION_ACTION
                        | InteractionProtocol.NOTIFICATION_REMOTE_VIEW : 0);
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
