package nep.timeline.cirno.binder;

import android.app.ActivityManager;
import android.app.PendingIntent;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.ResolveInfo;
import android.os.Build;
import android.os.IBinder;
import android.os.IInterface;
import android.service.notification.StatusBarNotification;

import java.util.Map;
import java.util.Objects;

import nep.timeline.cirno.reflect.CakeReflection;
import nep.timeline.cirno.services.ActivityManagerService;

/** Sources and resolving rules for the first notification transport integration. */
final class NotificationInteraction {
    private final Object notificationService;
    private final Object supervisor;
    private final Object notificationLock;
    private final int activityType;

    record Revision(int source, int actionIndex, String key, long postTime, int user, Object notification, Object piKey,
                    Object stackIdentity, Intent fillIn, String fillType, int fillFlags, int launchFlags,
                    Intent resolvedIntent) {
        boolean matchesSend(Intent input, String type, int flags) {
            return flags == launchFlags && Objects.equals(fillType, type)
                    && (fillIn == null ? input == null : input != null && input.getSelector() == null
                            && input.getFlags() == fillFlags && fillIn.filterEquals(input));
        }
    }

    private NotificationInteraction(Object notificationService, Object supervisor, int activityType) {
        this.notificationService = notificationService;
        this.supervisor = supervisor;
        this.notificationLock = CakeReflection.getObjectField(notificationService, "mNotificationLock");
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
        return new NotificationInteraction(nms, supervisor,
                (int) CakeReflection.getStaticObjectField(ActivityManager.class, "INTENT_SENDER_ACTIVITY"));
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
        if (source == InteractionProtocol.NOTIFICATION_ACTION) {
            var actions = notification.actions;
            if (actions == null || actionIndex < 0 || actionIndex >= actions.length || actions[actionIndex] == null) return null;
            PendingIntent selected = actions[actionIndex].actionIntent;
            return selected != null && binder(selected) == sender ? record : null;
        }
        if (source != InteractionProtocol.NOTIFICATION_REMOTE_VIEW || actionIndex != -1
                || (notification.contentView == null && notification.bigContentView == null
                        && notification.headsUpContentView == null)) return null;
        if (!(CakeReflection.getObjectField(notification, "allPendingIntents") instanceof java.util.Set<?> intents)) return null;
        // The host additionally verifies the clicked view's own pending_intent_tag. Do not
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

    private static Object controllerLock(Object sender) {
        return CakeReflection.getObjectField(CakeReflection.getObjectField(sender, "controller"), "mLock");
    }

    private boolean pendingIntentCurrent(Revision revision, IBinder sender) {
        synchronized (controllerLock(sender)) {
            return !CakeReflection.getBooleanField(sender, "canceled")
                    && CakeReflection.getObjectField(sender, "key") == revision.piKey()
                    && CakeReflection.getObjectField(revision.piKey(), "allIntents") == revision.stackIdentity();
        }
    }

    <T> T ifCurrent(Revision revision, IBinder sender, java.util.function.Supplier<T> action) {
        // PendingIntent and notification locks are independent. Never nest one in the other.
        if (!pendingIntentCurrent(revision, sender)) return null;
        synchronized (notificationLock) {
            return notification(revision.source(), revision.actionIndex(), revision.key(), revision.postTime(),
                    revision.user(), sender) == revision.notification()
                    ? action.get() : null;
        }
    }

    record Candidate(Revision revision, InteractionOperations.Target target) {}

    Candidate resolve(int source, int actionIndex, String key, long postTime, int user, IBinder sender, int callerPid,
            Intent fillIn, String fillType, int launchFlags) {
        Object record;
        synchronized (notificationLock) { record = notification(source, actionIndex, key, postTime, user, sender); }
        if (record == null) return null;
        Object piKey;
        Intent[] stack;
        Intent intent;
        String type;
        int creatorUid;
        synchronized (controllerLock(sender)) {
            if (CakeReflection.getBooleanField(sender, "canceled")) return null;
            piKey = CakeReflection.getObjectField(sender, "key");
            if (CakeReflection.getIntField(piKey, "type") != activityType
                    || CakeReflection.getIntField(piKey, "userId") != user) return null;
            stack = (Intent[]) CakeReflection.getObjectField(piKey, "allIntents");
            if (stack == null || stack.length != 1 || stack[0] == null) return null;
            int flags = CakeReflection.getIntField(piKey, "flags");
            intent = new Intent((Intent) CakeReflection.getObjectField(piKey, "requestIntent"));
            type = (String) CakeReflection.getObjectField(piKey, "requestResolvedType");
            if ((flags & PendingIntent.FLAG_IMMUTABLE) == 0 && fillIn != null
                    && (intent.fillIn(fillIn, flags) & Intent.FILL_IN_DATA) != 0) type = fillType;
            creatorUid = CakeReflection.getIntField(sender, "uid");
        }
        intent.addFlags(launchFlags);
        // A resolver or a cross-profile forwarder is not the terminal target of this operation.
        if (creatorUid < 0 || intent.getComponent() == null || intent.getSelector() != null
                || (fillIn != null && fillIn.getSelector() != null)) return null;
        ResolveInfo resolved = (ResolveInfo) (Build.VERSION.SDK_INT < 34
                ? CakeReflection.callMethod(supervisor, "resolveIntent", intent, type, user, 0, creatorUid)
                : CakeReflection.callMethod(supervisor, "resolveIntent", intent, type, user, 0, creatorUid, callerPid));
        if (resolved == null || CakeReflection.getObjectField(resolved, "auxiliaryInfo") != null) return null;
        ActivityInfo info = resolved.activityInfo;
        if (info == null || !intent.getComponent().getPackageName().equals(info.packageName)
                || !intent.getComponent().getClassName().equals(info.name)) return null;
        var target = target(info);
        if (target == null || target.userId() != user) return null;
        return new Candidate(new Revision(source, actionIndex, key, postTime, user, record, piKey, stack,
                fillIn == null ? null : fillIn.cloneFilter(), fillType, fillIn == null ? 0 : fillIn.getFlags(),
                launchFlags, intent.cloneFilter()), target);
    }

    static InteractionOperations.Target target(ActivityInfo info) {
        if (info == null || info.applicationInfo == null || info.applicationInfo.uid < 0
                || info.packageName == null || info.name == null) return null;
        int uid = info.applicationInfo.uid;
        return new InteractionOperations.Target(info.packageName, info.name, uid,
                android.os.UserHandle.getUserHandleForUid(uid).hashCode(),
                CakeReflection.getLongField(info.applicationInfo, "longVersionCode"));
    }
}
