package io.github.adkimsm.cirno.binder;

import android.app.ActivityManager;
import android.app.PendingIntent;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.ComponentInfo;
import android.content.pm.ServiceInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.os.Build;
import android.os.IBinder;
import android.os.IInterface;
import android.service.notification.StatusBarNotification;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import io.github.adkimsm.cirno.reflect.CakeReflection;
import io.github.adkimsm.cirno.hooks.android.broadcast.InteractionBroadcastHook;
import io.github.adkimsm.cirno.services.ActivityManagerService;
import io.github.adkimsm.cirno.services.BackgroundStartProtection.Kind;

/** Notification evidence and ordered Activity destinations, never a replacement for platform resolution. */
final class NotificationInteraction {
    // Not a component name: separately match the exact registration object at dispatch.
    static final String REGISTERED_RECEIVER = "";
    private final Object notificationService;
    private final Object supervisor;
    private final Object notificationLock;
    private final Object userManager;
    private final Object amInternal;
    private final int activityType;

    record Revision(int source, int actionIndex, String key, long postTime, int user, Object notification, Object piKey,
                    Object stackIdentity, Object typesIdentity, Intent fillIn, String fillType, int launchFlags,
                    int callerUid, List<Intent> resolvedIntents, Kind kind, String broadcastType, List<Object> registrations,
                    boolean activitySender, int deliveryUser) {
        boolean matchesSend(Intent input, String type, int flags) {
            return NotificationIntents.matchesSend(fillIn, fillType, launchFlags, input, type, flags);
        }
    }

    private NotificationInteraction(Object notificationService, Object supervisor, Object userManager,
            Object amInternal, int activityType) {
        this.notificationService = notificationService;
        this.supervisor = supervisor;
        this.notificationLock = CakeReflection.getObjectField(notificationService, "mNotificationLock");
        this.userManager = userManager;
        this.amInternal = amInternal;
        this.activityType = activityType;
    }

    static NotificationInteraction connect(ClassLoader loader) {
        Class<?> local = CakeReflection.findClass("com.android.server.LocalServices", loader);
        Class<?> internal = CakeReflection.findClass("com.android.server.notification.NotificationManagerInternal", loader);
        Object manager = CakeReflection.callStaticMethod(local, "getService", new Class<?>[]{Class.class}, internal);
        if (manager == null) return null;
        Object nms = CakeReflection.getSurroundingThis(manager);
        Object ams = ActivityManagerService.getInstance();
        Object atm = CakeReflection.getObjectField(ams, "mActivityTaskManager");
        Object supervisor = CakeReflection.getObjectField(atm, "mTaskSupervisor");
        if (nms == null || supervisor == null) return null;
        CakeReflection.findField(nms.getClass(), "mNotificationsByKey");
        CakeReflection.findField(nms.getClass(), "mNotificationLock");
        Object users = Build.VERSION.SDK_INT < 34 ? null : CakeReflection.callStaticMethod(local, "getService",
                new Class<?>[]{Class.class}, CakeReflection.findClass("com.android.server.pm.UserManagerInternal", loader));
        if (Build.VERSION.SDK_INT >= 34 && users == null) return null;
        Object amInternal = CakeReflection.getObjectField(atm, "mAmInternal");
        if (amInternal == null) return null;
        Object[] resolveArgs = Build.VERSION.SDK_INT < 34
                ? new Object[]{Intent.class, String.class, int.class, int.class, int.class}
                : new Object[]{Intent.class, String.class, int.class, int.class, int.class, int.class};
        // Android 17 QPR2 widens flags to long. callMethod widens the int argument.
        if (Build.VERSION.SDK_INT >= 37 && CakeReflection.findMethodExactIfExists(
                supervisor.getClass(), "resolveIntent", resolveArgs) == null) resolveArgs[3] = long.class;
        require(supervisor.getClass(), "resolveIntent", ResolveInfo.class, resolveArgs);
        require(amInternal.getClass(), "getActivityInfoForUser", ActivityInfo.class, ActivityInfo.class, int.class);
        Object controller = CakeReflection.getObjectField(ams, "mPendingIntentController");
        Object userController = CakeReflection.getObjectField(controller, "mUserController");
        verifyCurrentUser(userController.getClass());
        if (Build.VERSION.SDK_INT >= 34) {
            require(android.os.UserManager.class, "isVisibleBackgroundUsersEnabled", boolean.class);
            require(users.getClass(), "isUserVisible", boolean.class, int.class);
        }
        return new NotificationInteraction(nms, supervisor, users, amInternal,
                (int) CakeReflection.getStaticObjectField(ActivityManager.class, "INTENT_SENDER_ACTIVITY"));
    }

    private static void require(Class<?> owner, String name, Class<?> returns, Object... args) {
        if (CakeReflection.findMethodExact(owner, name, args).getReturnType() != returns)
            throw new IllegalStateException("Unexpected notification resolver contract: " + name);
    }

    static void verifyCurrentUser(Class<?> owner) {
        if (CakeReflection.findMethodExactIfExists(owner, "getCurrentOrTargetUserId") != null) {
            require(owner, "getCurrentOrTargetUserId", int.class);
        } else if (CakeReflection.findField(owner, "mLock").getType() != Object.class
                || CakeReflection.findField(owner, "mCurrentUserId").getType() != int.class
                || CakeReflection.findField(owner, "mTargetUserId").getType() != int.class) {
            throw new IllegalStateException("Unsupported current user contract: " + owner.getName());
        }
    }

    static int currentOrTargetUser(Object controller) {
        if (CakeReflection.findMethodExactIfExists(controller.getClass(), "getCurrentOrTargetUserId") != null)
            return (int) CakeReflection.callMethod(controller, "getCurrentOrTargetUserId");
        synchronized (CakeReflection.getObjectField(controller, "mLock")) {
            int target = CakeReflection.getIntField(controller, "mTargetUserId");
            // UserHandle.USER_NULL; sendInner uses the same sentinel and lock after inlining.
            return target != -10000 ? target : CakeReflection.getIntField(controller, "mCurrentUserId");
        }
    }

    private Object notification(int source, int actionIndex, String key, long postTime, int user, IBinder sender) {
        var records = (Map<?, ?>) CakeReflection.getObjectField(notificationService, "mNotificationsByKey");
        Object record = records.get(key);
        if (record == null) return null;
        var sbn = (StatusBarNotification) CakeReflection.callMethod(record, "getSbn");
        if (sbn.getUserId() != user || sbn.getPostTime() != postTime) return null;
        var notification = sbn.getNotification();
        if (source == InteractionProtocol.NOTIFICATION_BODY) {
            PendingIntent selected = notification.contentIntent != null ? notification.contentIntent : notification.fullScreenIntent;
            return selected != null && binder(selected) == sender ? record : null;
        }
        if (source == InteractionProtocol.NOTIFICATION_ACTION || source == InteractionProtocol.NOTIFICATION_REPLY) {
            var actions = notification.actions;
            if (actions == null || actionIndex < 0 || actionIndex >= actions.length || actions[actionIndex] == null) return null;
            PendingIntent selected = actions[actionIndex].actionIntent;
            if (source == InteractionProtocol.NOTIFICATION_REPLY && (actions[actionIndex].getRemoteInputs() == null
                    || actions[actionIndex].getRemoteInputs().length == 0)) return null;
            return selected != null && binder(selected) == sender ? record : null;
        }
        if (source != InteractionProtocol.NOTIFICATION_REMOTE_VIEW || actionIndex != -1
                || (notification.contentView == null && notification.bigContentView == null
                        && notification.headsUpContentView == null)) return null;
        if (!(CakeReflection.getObjectField(notification, "allPendingIntents") instanceof java.util.Set<?> intents)) return null;
        // The host additionally verifies the clicked view's PI tag or collection template. Do not
        // accept a RemoteViews operation for which only a notification-level intent is known.
        if ((notification.contentIntent != null && binder(notification.contentIntent) == sender)
                || (notification.fullScreenIntent != null && binder(notification.fullScreenIntent) == sender)
                || (notification.deleteIntent != null && binder(notification.deleteIntent) == sender)) return null;
        for (Object candidate : intents) {
            if (candidate instanceof PendingIntent pi && binder(pi) == sender) return record;
        }
        return null;
    }

    private static IBinder binder(PendingIntent pi) {
        return ((IInterface) CakeReflection.callMethod(pi, "getTarget")).asBinder();
    }

    boolean isFullScreenSender(IBinder sender) {
        synchronized (notificationLock) {
            var records = (Map<?, ?>) CakeReflection.getObjectField(notificationService, "mNotificationsByKey");
            int inspected = 0;
            for (Object record : records.values()) {
                if (++inspected > InteractionOperations.GLOBAL_CAPACITY) return false;
                var sbn = (StatusBarNotification) CakeReflection.callMethod(record, "getSbn");
                var pending = sbn.getNotification().fullScreenIntent;
                if (pending != null && binder(pending) == sender) return true;
            }
            return false;
        }
    }

    private static Object controllerLock(Object sender) {
        return CakeReflection.getObjectField(CakeReflection.getObjectField(sender, "controller"), "mLock");
    }

    private boolean pendingIntentCurrent(Revision revision, IBinder sender) {
        if (deliveryUser(sender, revision.activitySender(), revision.callerUid()) != revision.deliveryUser()) return false;
        synchronized (controllerLock(sender)) {
            return !CakeReflection.getBooleanField(sender, "canceled")
                    && CakeReflection.getObjectField(sender, "key") == revision.piKey()
                    && CakeReflection.getObjectField(revision.piKey(), "allIntents") == revision.stackIdentity()
                    && CakeReflection.getObjectField(revision.piKey(), "allResolvedTypes") == revision.typesIdentity();
        }
    }

    <T> T ifCurrent(Revision revision, IBinder sender, java.util.function.Supplier<T> action) {
        // PendingIntent and notification locks are independent. Never nest one in the other.
        if (!pendingIntentCurrent(revision, sender)) return null;
        if (revision.source() == InteractionProtocol.TILE_ACTIVITY) return action.get();
        synchronized (notificationLock) {
            return notification(revision.source(), revision.actionIndex(), revision.key(), revision.postTime(),
                    revision.user(), sender) == revision.notification()
                    ? action.get() : null;
        }
    }

    record Candidate(Revision revision, List<InteractionOperations.Target> targets) {}

    private int deliveryUser(IBinder sender, boolean activitySender, int callerUid) {
        Object controller = CakeReflection.getObjectField(sender, "controller");
        int user = CakeReflection.getIntField(CakeReflection.getObjectField(sender, "key"), "userId");
        if (user != -2) return user;
        // Only AMS sendIntentSender has the visible-background-user redirect. ATMS does not.
        if (!activitySender && Build.VERSION.SDK_INT >= 34) {
            int callerUser = android.os.UserHandle.getUserHandleForUid(callerUid).hashCode();
            if (callerUser != 0 && Boolean.TRUE.equals(CakeReflection.callStaticMethod(
                    android.os.UserManager.class, "isVisibleBackgroundUsersEnabled"))
                    && Boolean.TRUE.equals(CakeReflection.callMethod(userManager, "isUserVisible", callerUser)))
                return callerUser;
        }
        return currentOrTargetUser(CakeReflection.getObjectField(controller, "mUserController"));
    }

    Candidate resolve(int source, int actionIndex, String key, long postTime, int user, IBinder sender, int callerUid, int callerPid,
            Intent fillIn, String fillType, int launchFlags, boolean activitySender, long deadline) {
        int notificationUser = user;
        Object record;
        synchronized (notificationLock) { record = notification(source, actionIndex, key, postTime, user, sender); }
        if (record == null) return null;
        return resolvePending(source, actionIndex, key, postTime, notificationUser, record, sender, callerUid, callerPid,
                fillIn, fillType, launchFlags, activitySender, deadline);
    }

    Candidate resolveTileActivity(IBinder sender, int user, int uid, int pid, Intent fill, String type, int flags, long deadline) {
        var result = resolvePending(InteractionProtocol.TILE_ACTIVITY, -1, null, 0, user, null, sender, uid, pid,
                fill, type, flags, false, deadline);
        return result != null && result.revision().kind() == Kind.ACTIVITY ? result : null;
    }

    private Candidate resolvePending(int source, int actionIndex, String key, long postTime, int notificationUser,
            Object record, IBinder sender, int callerUid, int callerPid, Intent fillIn, String fillType,
            int launchFlags, boolean activitySender, long deadline) {
        int user;
        Object piKey;
        Intent[] stack;
        Object stackIdentity;
        String[] types;
        Object typesIdentity;
        int flags;
        int creatorUid;
        Kind kind;
        synchronized (controllerLock(sender)) {
            if (CakeReflection.getBooleanField(sender, "canceled")) return null;
            piKey = CakeReflection.getObjectField(sender, "key");
            int type = CakeReflection.getIntField(piKey, "type");
            if (type == activityType) kind = Kind.ACTIVITY;
            else if (type == (int) CakeReflection.getStaticObjectField(ActivityManager.class, "INTENT_SENDER_SERVICE")
                    || type == (int) CakeReflection.getStaticObjectField(ActivityManager.class, "INTENT_SENDER_FOREGROUND_SERVICE"))
                kind = Kind.SERVICE;
            else if (type == (int) CakeReflection.getStaticObjectField(ActivityManager.class, "INTENT_SENDER_BROADCAST"))
                kind = Kind.BROADCAST;
            else return null;
            stackIdentity = CakeReflection.getObjectField(piKey, "allIntents");
            typesIdentity = CakeReflection.getObjectField(piKey, "allResolvedTypes");
            if (!(stackIdentity instanceof Intent[] original) || original.length == 0
                    || original.length > InteractionOperations.MAX_STEPS) return null;
            stack = new Intent[original.length];
            for (int i = 0; i < stack.length; i++) stack[i] = NotificationIntents.routingCopy(original[i]);
            types = typesIdentity == null ? null : ((String[]) typesIdentity).clone();
            if (types != null && types.length != stack.length) return null;
            // sendInner replaces the last stack element with requestIntent/requestResolvedType,
            // including after FLAG_UPDATE_CURRENT (whose requestResolvedType is still final).
            stack[stack.length - 1] = NotificationIntents.routingCopy(
                    (Intent) CakeReflection.getObjectField(piKey, "requestIntent"));
            if (types == null) types = new String[stack.length];
            types[types.length - 1] = (String) CakeReflection.getObjectField(piKey, "requestResolvedType");
            flags = CakeReflection.getIntField(piKey, "flags");
            creatorUid = CakeReflection.getIntField(sender, "uid");
        }
        // Only Activity PendingIntents dispatch an entire saved stack.
        if (kind != Kind.ACTIVITY) {
            stack = new Intent[]{stack[stack.length - 1]};
            types = new String[]{types[types.length - 1]};
        }
        user = deliveryUser(sender, activitySender, callerUid);
        if (source == InteractionProtocol.TILE_ACTIVITY && user != notificationUser) return null;
        if (creatorUid < 0 || user < 0) return null;
        var delivery = NotificationIntents.merge(stack, types, flags, fillIn, fillType, launchFlags);
        if (delivery == null) return null;
        var targets = new ArrayList<InteractionOperations.Target>();
        var intents = new ArrayList<Intent>();
        var registrations = new ArrayList<Object>();
        for (int i = 0; i < delivery.intents().length; i++) {
            if (android.os.SystemClock.elapsedRealtime() >= deadline) return null;
            Intent intent = delivery.intents()[i];
            if (kind == Kind.BROADCAST) {
                ComponentName component = intent.getComponent();
                if ((intent.getFlags() & Intent.FLAG_RECEIVER_REGISTERED_ONLY) == 0) {
                    if (component != null && intent.getSelector() == null) {
                        var target = resolveExplicitReceiver(intent, user, creatorUid);
                        if (target == null) return null;
                        targets.add(target);
                        registrations.add(null);
                    } else {
                        var candidates = resolveImplicitReceivers(intent, delivery.types()[i], user, creatorUid);
                        if (candidates == null) return null;
                        targets.addAll(candidates);
                        for (int j = 0; j < candidates.size(); j++) registrations.add(null);
                    }
                }
                // AMS uses the original broadcast filter for dynamic receivers. PMS separately
                // applies its selector for manifest resolution; do not substitute one for both.
                if (component == null) {
                    var candidates = InteractionBroadcastHook.resolveRegistrations(intent, delivery.types()[i], user);
                    if (candidates == null) return null;
                    for (var candidate : candidates) {
                        var target = resolveRegisteredOwner(candidate.info(), candidate.packageName(), user, creatorUid);
                        if (target != null) {
                            targets.add(target);
                            registrations.add(candidate.filter());
                        }
                    }
                }
                if (targets.isEmpty() || targets.size() > InteractionOperations.MAX_STEPS) return null;
                intents.add(NotificationIntents.routingCopy(intent));
                continue;
            }
            if (kind == Kind.SERVICE) {
                Object ams = ActivityManagerService.getInstance();
                Object pm = CakeReflection.callMethod(ams, "getPackageManagerInternal");
                long queryFlags = ((Number) CakeReflection.getStaticObjectField(ams.getClass(), "STOCK_PM_FLAGS")).longValue()
                        | ((Number) CakeReflection.getStaticObjectField(PackageManager.class, "MATCH_DEBUG_TRIAGED_MISSING")).longValue();
                ResolveInfo resolved = (ResolveInfo) CakeReflection.callMethod(pm, "resolveService",
                        serviceResolveArgs(Build.VERSION.SDK_INT), serviceResolveValues(Build.VERSION.SDK_INT,
                                intent, delivery.types()[i], queryFlags, user, creatorUid));
                ServiceInfo info = resolved == null ? null : resolved.serviceInfo;
                if (info == null || (info.flags & (ServiceInfo.FLAG_EXTERNAL_SERVICE | ServiceInfo.FLAG_SINGLE_USER)) != 0)
                    return null;
                var target = target(info);
                if (target == null || target.userId() != user) return null;
                intents.add(NotificationIntents.routingCopy(intent));
                targets.add(target);
                continue;
            }
            // startActivities resolves using callingPid=-1; a single Request uses realCallingPid.
            int resolvePid = delivery.intents().length > 1 ? -1 : callerPid;
            ResolveInfo resolved = (ResolveInfo) (Build.VERSION.SDK_INT < 34
                    ? CakeReflection.callMethod(supervisor, "resolveIntent", intent, delivery.types()[i], user, 0, creatorUid)
                    : CakeReflection.callMethod(supervisor, "resolveIntent", intent, delivery.types()[i], user, 0, creatorUid, resolvePid));
            if (resolved == null || CakeReflection.getObjectField(resolved, "auxiliaryInfo") != null) return null;
            ActivityInfo info = (ActivityInfo) CakeReflection.callMethod(amInternal, "getActivityInfoForUser",
                    new Class<?>[]{ActivityInfo.class, int.class}, resolved.activityInfo, user);
            // The prepared destination may be the platform picker/forwarder itself. Its later
            // selection is a new independently verified operation, never the original grant.
            if (info == null || !supportsActivity(info)) return null;
            var target = target(info);
            if (target == null || target.userId() != user) return null;
            intent.setComponent(new ComponentName(info.packageName, info.name));
            targets.add(target);
            intents.add(NotificationIntents.routingCopy(intent));
        }
        if (android.os.SystemClock.elapsedRealtime() >= deadline) return null;
        return new Candidate(new Revision(source, actionIndex, key, postTime, notificationUser, record, piKey,
                stackIdentity, typesIdentity, NotificationIntents.routingCopy(fillIn), fillType,
                launchFlags, callerUid, List.copyOf(intents), kind,
                 kind == Kind.BROADCAST ? delivery.types()[0] : null,
                 java.util.Collections.unmodifiableList(registrations), activitySender, user), List.copyOf(targets));
    }

    private static InteractionOperations.Target resolveExplicitReceiver(Intent intent, int user, int creatorUid) {
        Object ams = ActivityManagerService.getInstance();
        Object pm = CakeReflection.callMethod(ams, "getPackageManagerInternal");
        ComponentName component = intent.getComponent();
        if (Boolean.TRUE.equals(CakeReflection.callMethod(pm, "filterAppAccess", component.getPackageName(), creatorUid, user)))
            return null;
        // Explicit manifest lookup only. The normal broadcast resolver still runs with its own
        // filters at dispatch; preparation is not an exemption from Cirno's query filter.
        Class<?> globals = CakeReflection.findClass("android.app.AppGlobals", null);
        Object service = CakeReflection.callStaticMethod(globals, "getPackageManager");
        int sdk = Build.VERSION.SDK_INT;
        int flags = (int) CakeReflection.getStaticObjectField(ams.getClass(), "STOCK_PM_FLAGS")
                | (int) CakeReflection.getStaticObjectField(PackageManager.class, "MATCH_DEBUG_TRIAGED_MISSING");
        ActivityInfo info = (ActivityInfo) (sdk <= 32
                ? CakeReflection.callMethod(service, "getReceiverInfo", new Class<?>[]{ComponentName.class, int.class, int.class}, component, flags, user)
                : CakeReflection.callMethod(service, "getReceiverInfo", new Class<?>[]{ComponentName.class, long.class, int.class}, component, (long) flags, user));
        if (info == null || (info.flags & ActivityInfo.FLAG_SINGLE_USER) != 0) return null;
        var result = target(info);
        return result != null && result.userId() == user && Objects.equals(info.name, component.getClassName())
                && Objects.equals(info.packageName, component.getPackageName()) ? result : null;
    }

    private static List<InteractionOperations.Target> resolveImplicitReceivers(Intent intent, String type, int user, int creatorUid) {
        Object ams = ActivityManagerService.getInstance();
        Object pm = CakeReflection.callMethod(ams, "getPackageManagerInternal");
        int flags = (int) CakeReflection.getStaticObjectField(ams.getClass(), "STOCK_PM_FLAGS")
                | (int) CakeReflection.getStaticObjectField(PackageManager.class, "MATCH_DEBUG_TRIAGED_MISSING");
        Intent query = NotificationIntents.routingCopy(intent).addFlags(Intent.FLAG_EXCLUDE_STOPPED_PACKAGES);
        var receivers = io.github.adkimsm.cirno.hooks.android.broadcast.AutostartBlockHook.queryForPreparation(query, () -> {
            if (Build.VERSION.SDK_INT <= 32) {
                var globals = CakeReflection.findClass("android.app.AppGlobals", null);
                Object service = CakeReflection.callStaticMethod(globals, "getPackageManager");
                Object slice = CakeReflection.callMethod(service, "queryIntentReceivers",
                        new Class<?>[]{Intent.class, String.class, int.class, int.class}, query, type, flags, user);
                return slice == null ? null : (List<?>) CakeReflection.callMethod(slice, "getList");
            }
            if (Build.VERSION.SDK_INT <= 34)
                return (List<?>) CakeReflection.callMethod(pm, "queryIntentReceivers", query, type, (long) flags,
                        creatorUid, user, true);
            // AMS broadcastIntentInPackage passes callingPid=-1 for the creator.
            return (List<?>) CakeReflection.callMethod(pm, "queryIntentReceivers", query, type, (long) flags,
                    creatorUid, -1, user, true);
        });
        if (receivers == null) return List.of();
        if (receivers.size() > InteractionOperations.MAX_STEPS) return null;
        var targets = new ArrayList<InteractionOperations.Target>();
        for (Object receiver : receivers) {
            if (!(receiver instanceof ResolveInfo resolved)) return null;
            ActivityInfo info = resolved.activityInfo;
            if (info == null || (info.flags & ActivityInfo.FLAG_SINGLE_USER) != 0) return null;
            if (Boolean.TRUE.equals(CakeReflection.callMethod(pm, "filterAppAccess", info.packageName, creatorUid, user))) continue;
            var result = target(info);
            if (result == null || result.userId() != user) return null;
            targets.add(result);
        }
        return targets;
    }

    private static InteractionOperations.Target resolveRegisteredOwner(android.content.pm.ApplicationInfo info,
            String pkg, int user, int creatorUid) {
        Object pm = CakeReflection.callMethod(ActivityManagerService.getInstance(), "getPackageManagerInternal");
        if (info.uid < 0
                || Boolean.TRUE.equals(CakeReflection.callMethod(pm, "filterAppAccess", pkg, creatorUid, user))
                || android.os.UserHandle.getUserHandleForUid(info.uid).hashCode() != user) return null;
        Object service = CakeReflection.callStaticMethod(CakeReflection.findClass("android.app.AppGlobals", null), "getPackageManager");
        var installed = (android.content.pm.ApplicationInfo) CakeReflection.callMethod(service, "getApplicationInfo",
                Build.VERSION.SDK_INT <= 32 ? new Class<?>[]{String.class, int.class, int.class}
                        : new Class<?>[]{String.class, long.class, int.class},
                Build.VERSION.SDK_INT <= 32 ? new Object[]{pkg, 0, user} : new Object[]{pkg, 0L, user});
        return installed == null || installed.uid != info.uid || !pkg.equals(installed.packageName) ? null
                : new InteractionOperations.Target(pkg, REGISTERED_RECEIVER, info.uid, user,
                        CakeReflection.getLongField(installed, "longVersionCode"));
    }

    static InteractionOperations.Target target(ComponentInfo info) {
        if (info == null || info.applicationInfo == null || info.applicationInfo.uid < 0
                || info.packageName == null || info.name == null) return null;
        int uid = info.applicationInfo.uid;
        return new InteractionOperations.Target(info.packageName, info.name, uid,
                android.os.UserHandle.getUserHandleForUid(uid).hashCode(),
                CakeReflection.getLongField(info.applicationInfo, "longVersionCode"));
    }

    static boolean supportsActivity(ActivityInfo info) {
        if (info == null || info.applicationInfo == null) return false;
        if (!"android".equals(info.packageName) && !"com.android.intentresolver".equals(info.packageName)) return true;
        if ((info.applicationInfo.flags & (android.content.pm.ApplicationInfo.FLAG_SYSTEM
                | android.content.pm.ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) == 0) return false;
        return systemActivity(info.packageName, info.name, info.processName);
    }

    static boolean systemActivity(String pkg, String name, String process) {
        if ("com.android.intentresolver".equals(pkg))
            return pkg.equals(process) && ("com.android.intentresolver.ChooserActivity".equals(name)
                    || "com.android.intentresolver.ResolverActivity".equals(name));
        if (!"android".equals(pkg)) return false;
        return "com.android.internal.app.ChooserActivity".equals(name) && "android:ui".equals(process)
                || "com.android.internal.app.ResolverActivity".equals(name) && "system:ui".equals(process)
                || ("com.android.internal.app.ForwardIntentToParent".equals(name)
                        || "com.android.internal.app.ForwardIntentToManagedProfile".equals(name)) && "system".equals(process);
    }

    static Class<?>[] serviceResolveArgs(int sdk) {
        return sdk <= 32 ? new Class<?>[]{Intent.class, String.class, int.class, int.class, int.class}
                : sdk <= 34 ? new Class<?>[]{Intent.class, String.class, long.class, int.class, int.class}
                : new Class<?>[]{Intent.class, String.class, long.class, int.class, int.class, int.class};
    }

    private static Object[] serviceResolveValues(int sdk, Intent intent, String type, long flags, int user, int uid) {
        if (sdk <= 32) return new Object[]{intent, type, (int) flags, user, uid};
        if (sdk <= 34) return new Object[]{intent, type, flags, user, uid};
        return new Object[]{intent, type, flags, user, uid, -1};
    }
}
