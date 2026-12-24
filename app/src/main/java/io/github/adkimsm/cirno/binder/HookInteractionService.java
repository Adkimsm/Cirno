package io.github.adkimsm.cirno.binder;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ActivityInfo;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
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

import io.github.adkimsm.cirno.hooks.android.broadcast.InteractionBroadcastHook;
import io.github.adkimsm.cirno.hooks.android.audio.BluetoothMediaSource;
import io.github.adkimsm.cirno.log.Log;
import io.github.adkimsm.cirno.log.Diagnostics;
import io.github.adkimsm.cirno.master.AndroidHooks;
import io.github.adkimsm.cirno.reflect.CakeReflection;
import io.github.adkimsm.cirno.services.ActivityManagerService;
import io.github.adkimsm.cirno.services.BackgroundStartRuntime;
import io.github.adkimsm.cirno.services.BackgroundStartProtection;
import io.github.adkimsm.cirno.services.ProcessIdentityAdapter;
import io.github.adkimsm.cirno.threads.Handlers;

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
    private final TileBindAttempts tileAttempts = new TileBindAttempts();
    private final TileClickEvidence tileClicks = new TileClickEvidence();
    private volatile NotificationInteraction notifications;
    private volatile Trust trust;
    private volatile boolean stopped;
    private volatile long packageRevision;

    private final BroadcastReceiver changes = new BroadcastReceiver() {
        @Override public void onReceive(Context ignored, Intent intent) {
            String action = intent.getAction();
            String pkg = intent.getData() == null ? null : intent.getData().getSchemeSpecificPart();
            int uid = intent.getIntExtra(Intent.EXTRA_UID, -1);
            int user = intent.getIntExtra("android.intent.extra.user_handle", -1);
            boolean userChange = USER_SWITCHED.equals(action) || USER_REMOVED.equals(action) || USER_ADDED.equals(action);
            boolean refreshBluetooth = userChange || "com.android.bluetooth".equals(pkg) || Intent.ACTION_UID_REMOVED.equals(action);
            if (refreshBluetooth) BluetoothMediaSource.invalidate();
            if (pkg != null || userChange || Intent.ACTION_UID_REMOVED.equals(action)) {
                synchronized (HookInteractionService.this) {
                    if (stopped) return;
                    ++packageRevision;
                    operations.clear();
                    tileAttempts.clear();
                    tileClicks.clear();
                    if (USER_SWITCHED.equals(action)) BackgroundStartProtection.clear();
                    else if (pkg != null || USER_REMOVED.equals(action) || Intent.ACTION_UID_REMOVED.equals(action)) {
                        int resolvedUser = uid >= 0 ? UserHandle.getUserHandleForUid(uid).hashCode() : user;
                        BackgroundStartProtection.invalidateOwner(pkg, resolvedUser, pkg == null ? uid : -1);
                    }
                }
                InteractionBroadcastHook.invalidateQueued();
                AndroidHooks.invalidateInteractionOrigins();
            }
            if (refreshBluetooth) BluetoothMediaSource.refresh(context);
            if (Intent.ACTION_UID_REMOVED.equals(action) && !hasTrustedUid(trust, uid)) return;
            if (pkg != null && InteractionHost.fromPackage(pkg) == null) return;
            reloadTrust();
        }
    };

    private HookInteractionService(Context context) { this.context = context; }

    /** Called on the existing Binder handler, outside framework locks. */
    public static void appendPublication(Context context, Bundle registration) {
        if (Build.VERSION.SDK_INT < 31) return;
        HookInteractionService service = forPublication(context);
        if (service != null) {
            service.connectSources();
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
            BluetoothMediaSource.refresh(context);
            service.connectSources();
            service.reloadTrust();
        } catch (Throwable e) {
            service.stop();
            Log.w("Interaction channel is unavailable", e);
        }
        return service.isCurrent() ? service : null;
    }

    private void connectSources() {
        if (!isCurrent() || notifications != null) return;
        try {
            var source = NotificationInteraction.connect(ActivityManagerService.getInstance().getClass().getClassLoader());
            if (isCurrent()) notifications = source;
            updateReadiness();
        } catch (Throwable error) {
            Diagnostics.warn("Notification interaction source unavailable", error);
            updateReadiness();
        }
    }

    public static void refreshReadiness() {
        HookInteractionService service = active;
        if (service != null) service.updateReadiness();
    }

    private synchronized void updateReadiness() {
        boolean wasReady = BackgroundStartRuntime.isReady(runtimeEpoch);
        boolean ready = isCurrent() && trust != null && notifications != null
                && AndroidHooks.componentStartDependenciesReady() && sessions.systemUiReady();
        if (ready) BackgroundStartRuntime.markReady(runtimeEpoch);
        else BackgroundStartRuntime.suspend(runtimeEpoch);
        if (wasReady != BackgroundStartRuntime.isReady(runtimeEpoch)) {
            if (ready) Log.i("组件门禁 READY：交互来源及运行状态成组就绪");
            else Log.w("组件门禁 NOT_READY：交互来源或依赖未就绪，已暂停门禁");
        }
    }

    @Override public Bundle reportCapabilities(IBinder session, int capabilities) {
        var snapshot = trust;
        if (!isCurrent() || snapshot == null) return reply(InteractionProtocol.NOT_READY);
        int uid = Binder.getCallingUid(), pid = Binder.getCallingPid();
        if (!hasTrustedUid(snapshot, uid)) return reply(InteractionProtocol.INVALID);
        var owner = sessions.find(snapshot, session, identify(snapshot, uid, pid));
        synchronized (this) {
            if (!isCurrent() || trust != snapshot) return reply(InteractionProtocol.NOT_READY);
            if (owner == null || !sessions.reportCapabilities(owner, capabilities))
                return reply(InteractionProtocol.INVALID);
            updateReadiness();
        }
        return reply(InteractionProtocol.READY);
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
            BackgroundStartRuntime.suspend(runtimeEpoch);
            trust = null;
        }
        unlink(sessions.close());
        operations.clear();
        tileAttempts.clear();
        tileClicks.clear();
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
            BackgroundStartRuntime.suspend(runtimeEpoch);
            old = sessions.changeTrust(next);
            operations.clear();
            tileAttempts.clear();
            tileClicks.clear();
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
                InteractionHost host = InteractionHost.fromProcess(app.packageName,
                        (String) CakeReflection.getObjectField(record, "processName"));
                if (host == null || !snapshot.hosts.contains(new Installed(host, uid)) || !host.matchesApp(app)
                        || !host.processName.equals(CakeReflection.getObjectField(record, "processName"))) return null;
                Object thread = ProcessIdentityAdapter.thread(record);
                long startSeq = ProcessIdentityAdapter.startSeq(record);
                if (!(thread instanceof IInterface appThread) || startSeq <= 0) return null;
                IBinder threadBinder = appThread.asBinder();
                if (threadBinder == null || !threadBinder.isBinderAlive()) return null;
                return new InteractionSessions.Host(host, uid, pid, record, startSeq, threadBinder);
            }
        } catch (Throwable error) {
            Diagnostics.warn("交互宿主身份读取失败", error);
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
        var existing = sessions.findClient(snapshot, host, clientEpoch);
        if (existing != null && sessions.isCurrent(existing)) {
            Bundle response = reply(InteractionProtocol.READY);
            response.putBinder(InteractionProtocol.SESSION, (IBinder) existing.token());
            return response;
        }
        IBinder thread = (IBinder) host.thread();

        AtomicBoolean died = new AtomicBoolean();
        InteractionSessions.Session[] reference = new InteractionSessions.Session[1];
        IBinder.DeathRecipient death = () -> {
            died.set(true);
            boolean removed;
            synchronized (HookInteractionService.this) {
                removed = sessions.remove(reference[0]);
                updateReadiness();
            }
            if (removed) {
                operations.invalidate(reference[0]);
                tileAttempts.invalidate(reference[0]);
                tileClicks.invalidate(reference[0]);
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
        InteractionSessions.Publish result;
        boolean removed;
        synchronized (this) {
            result = sessions.publish(snapshot, session, () -> isCurrent() && !died.get());
            // A death may race between linkToDeath and publication. Only the exact entry is removed.
            removed = died.get() && sessions.remove(session);
            updateReadiness();
        }
        if (removed) unlink(session);
        if (result.displaced() != null) {
            operations.invalidate(result.displaced());
            tileAttempts.invalidate(result.displaced());
            tileClicks.invalidate(result.displaced());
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
        if (owner == null) return reply(InteractionProtocol.NOT_READY);
        int kind;
        try { kind = request.getInt(InteractionProtocol.SOURCE, -1); }
        catch (RuntimeException ignored) { return reply(InteractionProtocol.INVALID); }
        if (kind == InteractionProtocol.SHARE_SELECTION)
            return prepareShare(snapshot, owner, request, deadline);
        if (owner.host().kind() != InteractionHost.SYSTEM_UI) return reply(InteractionProtocol.INVALID);
        if (kind == InteractionProtocol.TILE_BIND_ATTEMPT) return prepareTileAttempt(snapshot, owner, request, deadline);
        if (kind == InteractionProtocol.TILE_CANDIDATE || kind == InteractionProtocol.TILE_CLICK
                || kind == InteractionProtocol.TILE_ON_CLICK || kind == InteractionProtocol.TILE_ACTIVITY)
            return prepareTile(snapshot, owner, request, kind, deadline);
        var source = notifications;
        if (source == null || !AndroidHooks.canTrackNotificationActivity()) return reply(InteractionProtocol.NOT_READY);
        long preparedRevision;
        synchronized (this) { preparedRevision = packageRevision; }
        Runnable cancel = null;
        try {
            if (kind != InteractionProtocol.NOTIFICATION_BODY && kind != InteractionProtocol.NOTIFICATION_ACTION
                    && kind != InteractionProtocol.NOTIFICATION_REMOTE_VIEW && kind != InteractionProtocol.NOTIFICATION_REPLY)
                return reply(InteractionProtocol.NOT_READY);
            String key = request.getString(InteractionProtocol.NOTIFICATION_KEY);
            int user = request.getInt(InteractionProtocol.USER_ID, -1);
            IBinder sender = request.getBinder(InteractionProtocol.PENDING_INTENT);
            if (key == null || key.isEmpty() || user < 0 || !(sender instanceof Binder))
                return reply(InteractionProtocol.INVALID);
            long identity = Binder.clearCallingIdentity();
            try {
                Intent fillIn = (Intent) request.getParcelable(InteractionProtocol.FILL_IN);
                boolean challenge = request.getBoolean(InteractionProtocol.WORK_CHALLENGE);
                if (challenge && kind != InteractionProtocol.NOTIFICATION_BODY) return reply(InteractionProtocol.INVALID);
                var candidate = source.resolve(kind, request.getInt(InteractionProtocol.ACTION_INDEX, -1), key,
                        request.getLong(InteractionProtocol.POST_TIME), user, sender,
                        uid, pid, fillIn, request.getString(InteractionProtocol.RESOLVED_TYPE),
                        request.getInt(InteractionProtocol.LAUNCH_FLAGS), challenge || InteractionProtocol.usesActivitySender(kind), deadline);
                if (candidate == null) return reply(SystemClock.elapsedRealtime() >= deadline
                        ? InteractionProtocol.TIMEOUT : InteractionProtocol.INVALID);
                if (!canTrack(candidate.revision().kind())) return reply(InteractionProtocol.NOT_READY);
                var recovery = InteractionRecovery.prepare(candidate.targets(), runtimeEpoch, deadline,
                        candidate.revision().kind());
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
                            candidate.targets(), recovery.current(), cancel, now);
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
                var last = candidate.targets().get(candidate.targets().size() - 1);
                response.putString(InteractionProtocol.TARGET_PACKAGE, last.packageName());
                response.putString(InteractionProtocol.TARGET_CLASS, last.className());
                response.putStringArray(InteractionProtocol.TARGET_PACKAGES,
                        candidate.targets().stream().map(InteractionOperations.Target::packageName).toArray(String[]::new));
                response.putStringArray(InteractionProtocol.TARGET_CLASSES,
                        candidate.targets().stream().map(InteractionOperations.Target::className).toArray(String[]::new));
                response.putIntArray(InteractionProtocol.TARGET_UIDS,
                        candidate.targets().stream().mapToInt(InteractionOperations.Target::uid).toArray());
                response.putIntArray(InteractionProtocol.TARGET_USERS,
                        candidate.targets().stream().mapToInt(InteractionOperations.Target::userId).toArray());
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

    private Bundle prepareTileAttempt(Trust snapshot, InteractionSessions.Session owner, Bundle request, long deadline) {
        if (!AndroidHooks.canTrackTileBinding()) return reply(InteractionProtocol.NOT_READY);
        long revision = packageRevision;
        long identity = Binder.clearCallingIdentity();
        try {
            var component = (android.content.ComponentName) request.getParcelable(InteractionProtocol.TILE_COMPONENT);
            IBinder manager = request.getBinder(InteractionProtocol.TILE_MANAGER);
            int user = request.getInt(InteractionProtocol.USER_ID, -1);
            if (manager == null || manager instanceof Binder) return reply(InteractionProtocol.INVALID);
            var target = NotificationInteraction.target(tileInfo(component, user));
            if (target == null) return reply(InteractionProtocol.INVALID);
            var token = new Binder();
            TileBindAttempts.Attempt attempt;
            synchronized (this) {
                long now = SystemClock.elapsedRealtime();
                if (now >= deadline) return reply(InteractionProtocol.TIMEOUT);
                if (!isCurrent() || trust != snapshot || revision != packageRevision || !sessions.isCurrent(owner))
                    return reply(InteractionProtocol.NOT_READY);
                attempt = tileAttempts.publish(token, owner, manager, target, now);
                if (attempt == null) return reply(InteractionProtocol.CAPACITY);
                if (!sessions.isCurrent(owner)) {
                    tileAttempts.discard(token, owner);
                    return reply(InteractionProtocol.NOT_READY);
                }
            }
            Handlers.binder.postDelayed(() -> tileAttempts.expire(SystemClock.elapsedRealtime()), TileBindAttempts.TTL_MS);
            Bundle result = reply(InteractionProtocol.READY);
            result.putBinder(InteractionProtocol.TILE_ATTEMPT, token);
            result.putLong(InteractionProtocol.EXPIRES_AT, attempt.expiresAt);
            return result;
        } catch (Throwable ignored) { return reply(InteractionProtocol.INVALID); }
        finally { Binder.restoreCallingIdentity(identity); }
    }

    private record TileRevision(TileClickEvidence.Proof proof, long packageRevision) {}

    private ServiceInfo tileInfo(android.content.ComponentName component, int user) throws PackageManager.NameNotFoundException {
        if (component == null || user < 0) return null;
        var userContext = (Context) CakeReflection.callMethod(context, "createContextAsUser",
                new Class<?>[]{UserHandle.class, int.class},
                CakeReflection.callStaticMethod(UserHandle.class, "of", new Class<?>[]{int.class}, user), 0);
        ServiceInfo info = userContext.getPackageManager().getServiceInfo(component,
                PackageManager.MATCH_DIRECT_BOOT_AWARE | PackageManager.MATCH_DIRECT_BOOT_UNAWARE);
        var target = NotificationInteraction.target(info);
        return target != null && target.userId() == user && component.getPackageName().equals(info.packageName)
                && component.getClassName().equals(info.name) && info.enabled && info.applicationInfo.enabled
                && "android.permission.BIND_QUICK_SETTINGS_TILE".equals(info.permission)
                && (info.flags & (ServiceInfo.FLAG_EXTERNAL_SERVICE | ServiceInfo.FLAG_SINGLE_USER)) == 0 ? info : null;
    }

    private Bundle prepareTile(Trust snapshot, InteractionSessions.Session owner, Bundle request, int kind, long deadline) {
        if (!AndroidHooks.canTrackTileClick()) return reply(InteractionProtocol.NOT_READY);
        long revision = packageRevision;
        long identity = Binder.clearCallingIdentity();
        Runnable cancel = null;
        try {
            IBinder dialog = request.getBinder(InteractionProtocol.TILE_DIALOG);
            IBinder manager = request.getBinder(InteractionProtocol.TILE_MANAGER);
            if (dialog == null || dialog instanceof Binder || manager == null || manager instanceof Binder || dialog == manager)
                return reply(InteractionProtocol.INVALID);
            if (kind == InteractionProtocol.TILE_CANDIDATE) {
                var component = (android.content.ComponentName) request.getParcelable(InteractionProtocol.TILE_COMPONENT);
                int user = request.getInt(InteractionProtocol.USER_ID, -1);
                if (tileInfo(component, user) == null) return reply(InteractionProtocol.INVALID);
                var nonce = new Binder();
                synchronized (this) {
                    long now = SystemClock.elapsedRealtime();
                    if (now >= deadline || !isCurrent() || trust != snapshot || revision != packageRevision
                            || !sessions.isCurrent(owner)) return reply(InteractionProtocol.NOT_READY);
                    IBinder sender = request.getBinder(InteractionProtocol.PENDING_INTENT);
                    if (sender != null && !(sender instanceof Binder)) return reply(InteractionProtocol.INVALID);
                    if (!tileClicks.record(nonce, owner, dialog, manager, component.getPackageName(), component.getClassName(), user, sender, now))
                        return reply(InteractionProtocol.CAPACITY);
                }
                Handlers.binder.postDelayed(() -> tileClicks.expire(SystemClock.elapsedRealtime()), TileClickEvidence.TTL_MS);
                Bundle result = reply(InteractionProtocol.READY);
                result.putBinder(InteractionProtocol.TILE_NONCE, nonce);
                return result;
            }
            if (kind == InteractionProtocol.TILE_ON_CLICK || kind == InteractionProtocol.TILE_ACTIVITY) {
                var operation = request.getBinder(InteractionProtocol.OPERATION);
                var prepared = operations.tileCandidate(operation, owner.host(), dialog, SystemClock.elapsedRealtime());
                if (prepared == null || prepared.session() != owner || !(prepared.revision() instanceof TileRevision tile)
                        || tile.packageRevision() != packageRevision || tile.proof().manager != manager
                        || !tileWindowCurrent(tile.proof())) return reply(InteractionProtocol.INVALID);
                var info = tileInfo(new android.content.ComponentName(tile.proof().pkg, tile.proof().cls), tile.proof().user);
                if (info == null || !prepared.targets().get(0).equals(NotificationInteraction.target(info))) return reply(InteractionProtocol.INVALID);
                if (kind == InteractionProtocol.TILE_ACTIVITY)
                    return prepareTileActivity(snapshot, owner, request, tile, prepared, deadline);
                if (tile.proof().sender != null) return reply(InteractionProtocol.INVALID);
                long now = SystemClock.elapsedRealtime();
                if (now >= deadline) return reply(InteractionProtocol.TIMEOUT);
                var claim = operations.claimOrResumeTile(prepared, now);
                if (claim == null || !claim.takeTileClick(NotificationInteraction.target(info), now))
                    return reply(InteractionProtocol.INVALID);
                return reply(InteractionProtocol.READY);
            }
            var proof = tileClicks.take(request.getBinder(InteractionProtocol.TILE_NONCE), owner, dialog, manager,
                    SystemClock.elapsedRealtime());
            if (proof == null || !tileWindowCurrent(proof)) return reply(InteractionProtocol.INVALID);
            var target = NotificationInteraction.target(tileInfo(new android.content.ComponentName(proof.pkg, proof.cls), proof.user));
            if (target == null) return reply(InteractionProtocol.INVALID);
            var recovery = InteractionRecovery.prepare(List.of(target), runtimeEpoch, deadline, BackgroundStartProtection.Kind.SERVICE);
            if (recovery.status() != InteractionProtocol.READY) return reply(recovery.status());
            cancel = recovery.cancel();
            if (!tileWindowCurrent(proof)) return reply(InteractionProtocol.INVALID);
            var operation = new Binder();
            InteractionOperations.Prepared prepared;
            synchronized (this) {
                long now = SystemClock.elapsedRealtime();
                if (now >= deadline || !isCurrent() || trust != snapshot || revision != packageRevision
                        || !sessions.isCurrent(owner) || !recovery.current().getAsBoolean()) return reply(InteractionProtocol.NOT_READY);
                prepared = operations.publish(operation, owner, dialog, new TileRevision(proof, revision), List.of(target),
                        () -> proof.valid && recovery.current().getAsBoolean(), cancel, now);
                if (prepared == null) return reply(InteractionProtocol.CAPACITY);
                if (!sessions.isCurrent(owner)) { operations.cancel(operation, owner); return reply(InteractionProtocol.NOT_READY); }
                cancel = null;
            }
            Handlers.binder.postDelayed(() -> operations.expire(SystemClock.elapsedRealtime()), InteractionOperations.CLAIM_WINDOW_MS);
            Bundle result = reply(InteractionProtocol.READY);
            result.putBinder(InteractionProtocol.OPERATION, operation);
            result.putLong(InteractionProtocol.EXPIRES_AT, prepared.expiresAt());
            return result;
        } catch (Throwable ignored) { return reply(InteractionProtocol.INVALID); }
        finally { Binder.restoreCallingIdentity(identity); if (cancel != null) cancel.run(); }
    }

    private Bundle prepareTileActivity(Trust snapshot, InteractionSessions.Session owner, Bundle request,
            TileRevision tile, InteractionOperations.Prepared tileOperation, long deadline) {
        if (notifications == null || !AndroidHooks.canTrackNotificationActivity()) return reply(InteractionProtocol.NOT_READY);
        deadline = Math.min(deadline, tileOperation.expiresAt());
        if (SystemClock.elapsedRealtime() >= deadline) return reply(InteractionProtocol.TIMEOUT);
        Runnable cancel = null;
        try {
            IBinder sender = request.getBinder(InteractionProtocol.PENDING_INTENT);
            if (sender == null || sender != tile.proof().sender) return reply(InteractionProtocol.INVALID);
            var candidate = notifications.resolveTileActivity(sender, tile.proof().user, owner.host().uid(), owner.host().pid(),
                    (Intent) request.getParcelable(InteractionProtocol.FILL_IN), request.getString(InteractionProtocol.RESOLVED_TYPE),
                    request.getInt(InteractionProtocol.LAUNCH_FLAGS), deadline);
            if (candidate == null) return reply(SystemClock.elapsedRealtime() >= deadline
                    ? InteractionProtocol.TIMEOUT : InteractionProtocol.INVALID);
            var recovery = InteractionRecovery.prepare(candidate.targets(), runtimeEpoch, deadline);
            if (recovery.status() != InteractionProtocol.READY) return reply(recovery.status());
            cancel = recovery.cancel();
            if (!tileWindowCurrent(tile.proof()) || notifications.ifCurrent(candidate.revision(), sender, () -> true) == null)
                return reply(InteractionProtocol.INVALID);
            var token = new Binder();
            InteractionOperations.Prepared prepared;
            synchronized (this) {
                long now = SystemClock.elapsedRealtime();
                if (now >= deadline || !isCurrent() || trust != snapshot || packageRevision != tile.packageRevision()
                        || !sessions.isCurrent(owner) || !recovery.current().getAsBoolean()) return reply(InteractionProtocol.NOT_READY);
                prepared = operations.publishUntil(token, owner, sender, candidate.revision(), candidate.targets(),
                        () -> tile.proof().valid && recovery.current().getAsBoolean(), cancel, now, tileOperation.expiresAt());
                if (prepared == null) return reply(InteractionProtocol.CAPACITY);
                var claim = operations.claimOrResumeTile(tileOperation, now);
                if (claim == null || !claim.takeTileClick(tileOperation.targets().get(0), now)) {
                    operations.cancel(token, owner);
                    return reply(InteractionProtocol.INVALID);
                }
                claim.finishTileClick(true);
                cancel = null;
            }
            Handlers.binder.postDelayed(() -> operations.expire(SystemClock.elapsedRealtime()), InteractionOperations.CLAIM_WINDOW_MS);
            Bundle result = reply(InteractionProtocol.READY);
            result.putBinder(InteractionProtocol.OPERATION, token);
            result.putLong(InteractionProtocol.EXPIRES_AT, prepared.expiresAt());
            return result;
        } catch (Throwable ignored) { return reply(InteractionProtocol.INVALID); }
        finally { if (cancel != null) cancel.run(); }
    }

    public static Object tileWindowCandidate(IBinder nonce, IBinder dialog, int uid, int pid) {
        var service = active;
        if (service == null || !service.isCurrent()) return null;
        var proof = service.tileClicks.candidate(nonce, uid, pid, dialog, SystemClock.elapsedRealtime());
        return proof != null && service.sessions.isCurrent(proof.session) ? proof : null;
    }

    public static void confirmTileWindow(Object evidence, Object wms, Object window) {
        var service = active;
        if (service != null && service.isCurrent() && evidence instanceof TileClickEvidence.Proof proof
                && service.sessions.isCurrent(proof.session))
            service.tileClicks.confirm(proof, wms, window, SystemClock.elapsedRealtime());
    }

    private static boolean tileWindowCurrent(TileClickEvidence.Proof proof) {
        if (proof == null || !proof.valid || proof.windowService == null || proof.window == null) return false;
        Object wms = proof.windowService;
        synchronized (CakeReflection.getObjectField(wms, "mGlobalLock")) {
            return CakeReflection.callMethod(CakeReflection.getObjectField(wms, "mRoot"), "getWindowToken", proof.dialog) == proof.window;
        }
    }

    public static void removeTileWindow(IBinder dialog) {
        var service = active;
        if (service != null && service.isCurrent()) service.tileClicks.removeDialog(dialog);
    }

    public static TileBinding claimTileBinding(IBinder token, Intent intent, int user, int uid, int pid, Object thread) {
        var service = active;
        if (service == null || !service.isCurrent() || !AndroidHooks.canTrackTileClick()
                || token == null || intent == null || intent.getSelector() != null) return null;
        var host = service.identify(service.trust, uid, pid);
        if (host == null || host.kind() != InteractionHost.SYSTEM_UI || !(thread instanceof IInterface appThread)
                || appThread.asBinder() != host.thread()) return null;
        // Dialog transport is read from the server-owned revision, never inferred from package identity.
        var prepared = service.operations.tileCandidateByToken(token, host, SystemClock.elapsedRealtime());
        if (prepared == null || !(prepared.revision() instanceof TileRevision tile) || tile.packageRevision() != service.packageRevision
                || !service.sessions.isCurrent(prepared.session())) return null;
        var proof = tile.proof();
        if (proof.user != user || !new android.content.ComponentName(proof.pkg, proof.cls).equals(intent.getComponent())
                || tileManager(intent) != proof.manager) return null;
        var claim = service.operations.claimOrResumeTile(prepared, SystemClock.elapsedRealtime());
        return claim != null && claim.takeTileBind(prepared.targets().get(0), SystemClock.elapsedRealtime())
                ? new TileBinding(service, claim, service.packageRevision) : null;
    }

    public static final class TileBinding {
        private final HookInteractionService service;
        private final InteractionOperations.Claim claim;
        private final long revision;
        private boolean matched;
        TileBinding(HookInteractionService service, InteractionOperations.Claim claim, long revision) {
            this.service = service; this.claim = claim; this.revision = revision;
        }
        public void resetMatch() { matched = false; }
        public boolean matches(ServiceInfo info) {
            matched = info != null && service.isCurrent() && service.packageRevision == revision
                    && service.sessions.isCurrent(claim.prepared().session())
                    && "android.permission.BIND_QUICK_SETTINGS_TILE".equals(info.permission)
                    && claim.matchesTileBind(NotificationInteraction.target(info), SystemClock.elapsedRealtime());
            return matched;
        }
        public void finish(boolean accepted) {
            claim.deliveredTileBind(accepted && matched && service.isCurrent() && service.packageRevision == revision
                    && service.sessions.isCurrent(claim.prepared().session()), SystemClock.elapsedRealtime());
        }
    }

    @Override public Bundle getAttemptResult(IBinder session, IBinder attempt) {
        var snapshot = trust;
        int uid = Binder.getCallingUid();
        if (!isCurrent() || !hasTrustedUid(snapshot, uid)) return reply(InteractionProtocol.NOT_READY);
        var owner = sessions.find(snapshot, session, identify(snapshot, uid, Binder.getCallingPid()));
        if (owner == null || owner.host().kind() != InteractionHost.SYSTEM_UI) return reply(InteractionProtocol.INVALID);
        Bundle result = reply(InteractionProtocol.READY);
        result.putInt(InteractionProtocol.ATTEMPT_RESULT, tileAttempts.take(attempt, owner, SystemClock.elapsedRealtime()));
        return result;
    }

    /** Invoked at the original AMS bind entry, before Binder identity is cleared. */
    public static TileAttempt claimTileAttempt(IBinder token, Intent intent, int user, int uid, int pid, Object thread) {
        var service = active;
        if (token == null || intent == null || intent.getComponent() == null || intent.getSelector() != null
                || !AndroidHooks.canTrackTileBinding()
                || service == null || !service.isCurrent()) return null;
        var host = service.identify(service.trust, uid, pid);
        if (host == null || host.kind() != InteractionHost.SYSTEM_UI || !(thread instanceof IInterface appThread)
                || appThread.asBinder() != host.thread()) return null;
        var component = intent.getComponent();
        var item = service.tileAttempts.claim(token, host, tileManager(intent), component.getPackageName(), component.getClassName(), user,
                SystemClock.elapsedRealtime());
        return item == null || !service.sessions.isCurrent(item.session) ? null
                : new TileAttempt(service, item, service.packageRevision);
    }

    private static IBinder tileManager(Intent intent) {
        Bundle extras = intent.getExtras();
        return extras == null ? null : extras.getBinder(InteractionProtocol.PLATFORM_TILE_TOKEN);
    }

    public static final class TileAttempt {
        private final HookInteractionService service;
        private final TileBindAttempts.Attempt attempt;
        private final long revision;
        private boolean blocked;

        private TileAttempt(HookInteractionService service, TileBindAttempts.Attempt attempt, long revision) {
            this.service = service; this.attempt = attempt; this.revision = revision;
        }

        public boolean matches(ServiceInfo info) {
            return service.isCurrent() && revision == service.packageRevision && service.sessions.isCurrent(attempt.session)
                    && info != null
                    && "android.permission.BIND_QUICK_SETTINGS_TILE".equals(info.permission)
                    && service.tileAttempts.matches(attempt, NotificationInteraction.target(info), SystemClock.elapsedRealtime());
        }

        public void blocked(ServiceInfo info) { if (matches(info)) blocked = true; }

        public void finish(boolean accepted) {
            if (service.isCurrent() && revision == service.packageRevision && service.sessions.isCurrent(attempt.session))
                service.tileAttempts.finish(attempt, blocked, accepted, SystemClock.elapsedRealtime());
        }
    }

    private Bundle prepareShare(Trust snapshot, InteractionSessions.Session owner, Bundle request, long deadline) {
        if (owner.host().kind() == InteractionHost.SYSTEM_UI || !AndroidHooks.canTrackShareSelection())
            return reply(InteractionProtocol.NOT_READY);
        long revision = packageRevision;
        long identity = Binder.clearCallingIdentity();
        Runnable cancel = null;
        try {
            var token = request.getBinder(InteractionProtocol.SOURCE_ACTIVITY);
            var intent = (Intent) request.getParcelable(InteractionProtocol.FILL_IN);
            int user = request.getInt(InteractionProtocol.USER_ID, -1);
            boolean asUser = request.getBoolean(InteractionProtocol.SHARE_AS_USER);
            var atm = CakeReflection.getObjectField(ActivityManagerService.getInstance(), "mActivityTaskManager");
            ShareSource source = shareSource(atm, owner.host(), token);
            boolean forwarder = owner.host().kind() == InteractionHost.PROFILE_FORWARDER;
            if (source == null || intent == null || (!forwarder && intent.getComponent() == null) || intent.getSelector() != null || user < 0)
                return reply(InteractionProtocol.INVALID);
            String type = request.getString(InteractionProtocol.RESOLVED_TYPE);
            Object supervisor = CakeReflection.getObjectField(atm, "mTaskSupervisor");
            int filterUid = asUser ? owner.host().uid() : source.filterUid();
            var resolved = (android.content.pm.ResolveInfo) (Build.VERSION.SDK_INT < 34
                    ? CakeReflection.callMethod(supervisor, "resolveIntent", intent, type, user, 0, filterUid)
                    : CakeReflection.callMethod(supervisor, "resolveIntent", intent, type, user, 0, filterUid, owner.host().pid()));
            var info = resolved == null ? null : (ActivityInfo) CakeReflection.callMethod(
                    CakeReflection.getObjectField(atm, "mAmInternal"), "getActivityInfoForUser",
                    new Class<?>[]{ActivityInfo.class, int.class}, resolved.activityInfo, user);
            var target = NotificationInteraction.target(info);
            if (target == null || target.userId() != user || intent.getComponent() != null
                    && (!target.packageName().equals(intent.getComponent().getPackageName())
                            || !target.className().equals(intent.getComponent().getClassName()))
                    || "android".equals(target.packageName()) || "com.android.intentresolver".equals(target.packageName())
                    || CakeReflection.getObjectField(resolved, "auxiliaryInfo") != null) return reply(InteractionProtocol.INVALID);
            var recovery = InteractionRecovery.prepare(List.of(target), runtimeEpoch, deadline);
            if (recovery.status() != InteractionProtocol.READY) return reply(recovery.status());
            cancel = recovery.cancel();
            if (!source.equals(shareSource(atm, owner.host(), token))) return reply(InteractionProtocol.INVALID);
            var operation = new Binder();
            InteractionOperations.Prepared prepared;
            synchronized (this) {
                long now = SystemClock.elapsedRealtime();
                if (now >= deadline) return reply(InteractionProtocol.TIMEOUT);
                if (!isCurrent() || trust != snapshot || packageRevision != revision || !sessions.isCurrent(owner)
                        || !recovery.current().getAsBoolean()) return reply(InteractionProtocol.NOT_READY);
                Intent resolvedIntent = NotificationIntents.routingCopy(intent)
                        .setComponent(new android.content.ComponentName(target.packageName(), target.className()));
                prepared = operations.publish(operation, owner, token,
                        new ShareRevision(source, NotificationIntents.routingCopy(intent), resolvedIntent, user, type, asUser),
                        List.of(target), recovery.current(), cancel, now);
                if (prepared == null) return reply(InteractionProtocol.CAPACITY);
                if (!sessions.isCurrent(owner)) {
                    operations.cancel(operation, owner);
                    return reply(InteractionProtocol.NOT_READY);
                }
                cancel = null;
            }
            Handlers.binder.postDelayed(() -> operations.expire(SystemClock.elapsedRealtime()), InteractionOperations.CLAIM_WINDOW_MS);
            Bundle result = reply(InteractionProtocol.READY);
            result.putBinder(InteractionProtocol.OPERATION, operation);
            result.putLong(InteractionProtocol.EXPIRES_AT, prepared.expiresAt());
            result.putString(InteractionProtocol.TARGET_PACKAGE, target.packageName());
            result.putString(InteractionProtocol.TARGET_CLASS, target.className());
            return result;
        } catch (Throwable ignored) {
            return reply(InteractionProtocol.INVALID);
        } finally {
            Binder.restoreCallingIdentity(identity);
            if (cancel != null) cancel.run();
        }
    }

    private static ShareSource shareSource(Object atm, InteractionSessions.Host host, IBinder token) {
        if (token == null || host == null || host.kind() == InteractionHost.SYSTEM_UI) return null;
        synchronized (CakeReflection.getObjectField(atm, "mGlobalLock")) {
            Object record = Build.VERSION.SDK_INT == 31
                    ? CakeReflection.callMethod(CakeReflection.getObjectField(atm, "mRootWindowContainer"), "isInAnyTask", token)
                    : CakeReflection.callStaticMethod(CakeReflection.findClass("com.android.server.wm.ActivityRecord",
                            atm.getClass().getClassLoader()), "isInAnyTask", token);
            if (record == null || CakeReflection.getBooleanField(record, "finishing")
                    || !host.kind().matchesActivity((ActivityInfo) CakeReflection.getObjectField(record, "info"))) return null;
            Object process = CakeReflection.getObjectField(record, "app");
            if (process == null || CakeReflection.getObjectField(process, "mOwner") != host.process()
                    || CakeReflection.getIntField(process, "mUid") != host.uid()
                    || ProcessIdentityAdapter.pid(process) != host.pid()
                    || !(ProcessIdentityAdapter.thread(process) instanceof IInterface thread)
                    || thread.asBinder() != host.thread()) return null;
            int launchedFrom = CakeReflection.getIntField(record, "launchedFromUid");
            boolean resolver = (boolean) CakeReflection.callMethod(record, "isResolverOrChildActivity");
            return new ShareSource(record, process, resolver ? 0 : launchedFrom);
        }
    }

    public static DispatchAuthorization claimShare(Object atm, IBinder operation, IBinder token, Intent intent,
            String type, int user, int uid, int pid, Object thread, boolean asUser) {
        var service = active;
        if (service == null || !service.isCurrent() || !AndroidHooks.canTrackShareSelection()
                || !service.operations.hasTransport(operation, token, uid, pid, SystemClock.elapsedRealtime())) return null;
        var host = service.identify(service.trust, uid, pid);
        if (host == null || !(thread instanceof IInterface appThread) || appThread.asBinder() != host.thread()) return null;
        var prepared = service.operations.candidate(operation, host, token, SystemClock.elapsedRealtime());
        if (prepared == null || !(prepared.revision() instanceof ShareRevision revision) || revision.user() != user
                || revision.asUser() != asUser
                || !java.util.Objects.equals(revision.type(), type) || !NotificationIntents.sameRouting(revision.intent(), intent)
                || !revision.source().equals(shareSource(atm, host, token)) || !service.sessions.isCurrent(prepared.session())) return null;
        var claim = service.operations.claim(prepared, SystemClock.elapsedRealtime());
        return claim == null ? null : new DispatchAuthorization(service, claim, null, service.packageRevision);
    }

    private record ShareSource(Object record, Object process, int filterUid) {}
    private record ShareRevision(ShareSource source, Intent intent, Intent resolvedIntent, int user, String type, boolean asUser) {}

    @Override public void finish(IBinder session, IBinder operation, int outcome) {
        var snapshot = trust;
        int uid = Binder.getCallingUid();
        if (!isCurrent() || session == null || operation == null || !hasTrustedUid(snapshot, uid)) return;
        var owner = sessions.find(snapshot, session, identify(snapshot, uid, Binder.getCallingPid()));
        if (owner != null) {
            var prepared = operations.tileCandidateByToken(operation, owner.host(), SystemClock.elapsedRealtime());
            if (prepared != null && prepared.session() == owner && prepared.revision() instanceof TileRevision tile) {
                if (outcome <= 0) {
                    tile.proof().valid = false;
                    operations.cancelTile(prepared, owner);
                }
                else {
                    var claim = operations.claimOrResumeTile(prepared, SystemClock.elapsedRealtime());
                    if (claim != null) claim.finishTileClick(true);
                }
            }
            operations.cancel(operation, owner);
        }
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
        if (!(candidate.revision() instanceof NotificationInteraction.Revision revision)) return null;
        if (remoteViewTransport != revision.activitySender()) return null;
        if (!canTrack(revision.kind())) return null;
        if (!revision.matchesSend(fillIn, resolvedType, flags)) return null;
        long packageRevision = service.packageRevision;
        var claim = service.notifications.ifCurrent(revision, sender,
                () -> service.operations.claim(candidate, SystemClock.elapsedRealtime()));
        return claim == null ? null : new DispatchAuthorization(service, claim, revision, packageRevision);
    }

    public static boolean isAutomaticFullScreen(IBinder sender, int uid, int pid) {
        var service = active;
        if (service == null || !service.isCurrent() || service.notifications == null
                || !hasTrustedUid(service.trust, uid)) return false;
        // Called at the outer send entry, before the PI/AMS/ATMS dispatch locks. Process
        // lookup releases AMS before copying NMS evidence; no platform locks are nested.
        var host = service.identify(service.trust, uid, pid);
        return host != null && host.kind() == InteractionHost.SYSTEM_UI
                && service.notifications.isFullScreenSender(sender);
    }

    private static boolean canTrack(BackgroundStartProtection.Kind kind) {
        return switch (kind) {
            case ACTIVITY -> AndroidHooks.canTrackNotificationActivity();
            case SERVICE -> AndroidHooks.canTrackNotificationService();
            case BROADCAST -> AndroidHooks.canTrackNotificationBroadcast();
            default -> false;
        };
    }

    public static final class DispatchAuthorization {
        private final HookInteractionService service;
        private final InteractionOperations.Claim claim;
        private final NotificationInteraction.Revision revision;
        private final long packageRevision;

        private DispatchAuthorization(HookInteractionService service, InteractionOperations.Claim claim,
                NotificationInteraction.Revision revision, long packageRevision) {
            this.service = service;
            this.claim = claim;
            this.revision = revision;
            this.packageRevision = packageRevision;
        }

        public boolean takeActivity(ActivityInfo info, Intent intent) {
            if (revision != null && revision.kind() != BackgroundStartProtection.Kind.ACTIVITY) { claim.reject(); return false; }
            int index = claim.nextIndex();
            var intents = activityIntents();
            boolean matched = service.isCurrent() && service.packageRevision == packageRevision
                    && service.sessions.isCurrent(claim.prepared().session())
                    && claim.prepared().current().getAsBoolean()
                    && index < intents.size() && NotificationIntents.sameResolvedFilter(intents.get(index), intent)
                    && claim.take(NotificationInteraction.target(info), SystemClock.elapsedRealtime());
            if (!matched) claim.reject();
            return matched;
        }

        public boolean matchesActivity(ActivityInfo info, Intent intent) {
            if (revision != null && revision.kind() != BackgroundStartProtection.Kind.ACTIVITY) return false;
            int index = claim.nextIndex() - 1;
            return service.isCurrent() && service.packageRevision == packageRevision
                    && service.sessions.isCurrent(claim.prepared().session())
                    && index >= 0 && NotificationIntents.sameResolvedFilter(activityIntents().get(index), intent)
                    && claim.matchesTaken(NotificationInteraction.target(info), SystemClock.elapsedRealtime());
        }

        private List<Intent> activityIntents() {
            return revision == null ? List.of(((ShareRevision) claim.prepared().revision()).resolvedIntent()) : revision.resolvedIntents();
        }

        public void deliveredActivity(ActivityInfo info, Intent intent) {
            if (matchesActivity(info, intent)) claim.delivered(NotificationInteraction.target(info), SystemClock.elapsedRealtime());
            else claim.reject();
        }

        public void rejectActivity() { claim.reject(); }

        public boolean takeService(ServiceInfo info, Intent intent) {
            boolean matched = revision != null && revision.kind() == BackgroundStartProtection.Kind.SERVICE && service.isCurrent()
                    && service.packageRevision == packageRevision
                    && service.sessions.isCurrent(claim.prepared().session())
                    && NotificationIntents.sameResolvedFilter(revision.resolvedIntents().get(0), intent)
                    && claim.take(NotificationInteraction.target(info), SystemClock.elapsedRealtime());
            if (!matched) claim.reject();
            return matched;
        }

        public boolean matchesService(ServiceInfo info, Intent intent) {
            return revision != null && revision.kind() == BackgroundStartProtection.Kind.SERVICE && service.isCurrent()
                    && service.packageRevision == packageRevision
                    && service.sessions.isCurrent(claim.prepared().session())
                    && NotificationIntents.sameResolvedFilter(revision.resolvedIntents().get(0), intent)
                    && claim.matchesTaken(NotificationInteraction.target(info), SystemClock.elapsedRealtime());
        }

        public void deliveredService(ServiceInfo info, Intent intent) {
            if (matchesService(info, intent)) claim.delivered(NotificationInteraction.target(info), SystemClock.elapsedRealtime());
            else claim.reject();
        }

        public boolean matchesBroadcast(Intent intent, String type, int user) {
            return revision != null && revision.kind() == BackgroundStartProtection.Kind.BROADCAST && user == revision.deliveryUser()
                    && java.util.Objects.equals(type, revision.broadcastType())
                    && NotificationIntents.sameResolvedFilter(revision.resolvedIntents().get(0), intent)
                    && broadcastCurrent();
        }

        public boolean matchesReceiver(ActivityInfo info) {
            return manifestIndex(info, false) >= 0;
        }

        public int broadcastTargetCount() { return claim.prepared().targets().size(); }

        public boolean canQueueBroadcast() {
            if (!broadcastCurrent()) return false;
            for (int i = 0; i < broadcastTargetCount(); i++)
                if (claim.canEnqueueBroadcast(i, SystemClock.elapsedRealtime())) return true;
            return false;
        }

        private int manifestIndex(ActivityInfo info, boolean available) {
            if (!broadcastCurrent()) return -1;
            var target = NotificationInteraction.target(info);
            for (int i = 0; i < broadcastTargetCount(); i++) {
                if (revision.registrations().get(i) == null && claim.prepared().targets().get(i).equals(target)
                        && (!available || claim.canEnqueueBroadcast(i, SystemClock.elapsedRealtime()))) return i;
            }
            return -1;
        }

        public boolean enqueueBroadcast(ActivityInfo info) {
            return claim.enqueueBroadcast(manifestIndex(info, true), NotificationInteraction.target(info), SystemClock.elapsedRealtime());
        }

        public boolean matchesRegisteredReceiver(Object filter, ApplicationInfo info, int user, String pkg) {
            return registrationIndex(filter, info, user, pkg, false) >= 0;
        }

        private int registrationIndex(Object filter, ApplicationInfo info, int user, String pkg, boolean available) {
            if (!broadcastCurrent() || filter == null || info == null || pkg == null) return -1;
            for (int i = 0; i < broadcastTargetCount(); i++) {
                var target = claim.prepared().targets().get(i);
                if (revision.registrations().get(i) == filter && target.uid() == info.uid && target.userId() == user
                        && target.packageName().equals(pkg) && pkg.equals(info.packageName)
                        && target.version() == CakeReflection.getLongField(info, "longVersionCode")
                        && (!available || claim.canEnqueueBroadcast(i, SystemClock.elapsedRealtime()))) return i;
            }
            return -1;
        }

        public boolean enqueueRegisteredReceiver(Object filter, ApplicationInfo info, int user, String pkg) {
            int index = registrationIndex(filter, info, user, pkg, true);
            return index >= 0 && claim.enqueueBroadcast(index, claim.prepared().targets().get(index), SystemClock.elapsedRealtime());
        }

        public boolean broadcastCurrent() {
            return revision != null && revision.kind() == BackgroundStartProtection.Kind.BROADCAST && service.isCurrent()
                    && service.packageRevision == packageRevision && service.sessions.isCurrent(claim.prepared().session());
        }

        public void cancelBroadcastRecovery() { claim.prepared().cancel().run(); }

        public void cancelBroadcastOwner(ApplicationInfo info) {
            if (info != null && claim.prepared().cancel() instanceof InteractionRecovery.Cancellation cancellation)
                cancellation.owner(info.packageName, UserHandle.getUserHandleForUid(info.uid).hashCode());
        }

        public void finish(boolean success) {
            if (revision != null && revision.kind() == BackgroundStartProtection.Kind.BROADCAST) claim.finishBroadcast(success);
            else claim.finish(success);
        }
    }

    private Bundle reply(int status) {
        Bundle result = new Bundle();
        result.putInt(InteractionProtocol.STATUS, status);
        result.putLong(InteractionProtocol.SERVER_EPOCH, epoch);
        result.putInt(InteractionProtocol.PROTOCOL_VERSION, InteractionProtocol.VERSION);
        int notificationsReady = notifications != null && AndroidHooks.canTrackNotificationActivity()
                ? InteractionProtocol.NOTIFICATION_BODY | InteractionProtocol.NOTIFICATION_ACTION
                        | InteractionProtocol.NOTIFICATION_REMOTE_VIEW | InteractionProtocol.NOTIFICATION_REPLY : 0;
        int tileReady = AndroidHooks.canTrackTileClick()
                ? InteractionProtocol.TILE_BIND_ATTEMPT | InteractionProtocol.TILE_CLICK
                        | InteractionProtocol.TILE_ON_CLICK | InteractionProtocol.TILE_CANDIDATE
                        | InteractionProtocol.TILE_ACTIVITY : 0;
        result.putInt(InteractionProtocol.CAPABILITIES, notificationsReady | tileReady
                | (AndroidHooks.canTrackShareSelection() ? InteractionProtocol.SHARE_SELECTION : 0));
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
