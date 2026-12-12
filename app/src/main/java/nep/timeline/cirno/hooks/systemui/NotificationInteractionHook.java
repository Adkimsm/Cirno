package nep.timeline.cirno.hooks.systemui;

import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.IntentSender;
import android.os.Build;
import android.os.Bundle;
import android.os.IBinder;
import android.os.IInterface;
import android.os.SystemClock;
import android.service.notification.StatusBarNotification;
import android.view.View;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import io.github.libxposed.api.XposedInterface.Chain;
import nep.timeline.cirno.binder.InteractionProtocol;
import nep.timeline.cirno.binder.NotificationIntents;
import nep.timeline.cirno.framework.HookTarget;
import nep.timeline.cirno.framework.MethodHook;
import nep.timeline.cirno.framework.XposedInstance;
import nep.timeline.cirno.hooks.android.intent.PendingIntentDispatchHook;
import nep.timeline.cirno.reflect.CakeHooker;
import nep.timeline.cirno.reflect.CakeReflection;

/** Carries a notification click only to the platform callback that sends its PendingIntent. */
public final class NotificationInteractionHook extends MethodHook {
    private final ThreadLocal<Click> building = new ThreadLocal<>();
    private final ThreadLocal<Click> sending = new ThreadLocal<>();
    private final ThreadLocal<Selection> selected = new ThreadLocal<>();
    private final ThreadLocal<View> interacting = new ThreadLocal<>();
    private final ThreadLocal<ReplySelection> replying = new ThreadLocal<>();
    private volatile boolean ready;
    private Method replyMethod;
    private int requiredHandles;
    private boolean capturedReply;
    private volatile WorkChallenge workChallenge;
    private String workChallengeAction;

    public NotificationInteractionHook(ClassLoader loader) { super(loader); }

    @Override protected HookTarget[] getTargets() {
        try { return resolveTargets(); }
        catch (RuntimeException | LinkageError error) {
            android.util.Log.e("Cirno.Notification", "Notification source resolution failed", error);
            throw error;
        }
    }

    private HookTarget[] resolveTargets() {
        int sdk = Build.VERSION.SDK_INT;
        if (sdk < 31) return new HookTarget[0];
        String animatorName = "com.android.systemui.animation.Activity" + (sdk >= 35 ? "Transition" : "Launch") + "Animator";
        Class<?> statusBar = CakeReflection.findClass(
                "com.android.systemui.statusbar.phone.StatusBarNotificationActivityStarter", classLoader);
        String entry = "com.android.systemui.statusbar.notification.collection.NotificationEntry";
        String row = "com.android.systemui.statusbar.notification.row.ExpandableNotificationRow";
        Method click = NotificationPlatformAdapter.optional(statusBar, "handleNotificationClickAfterPanelCollapsed", void.class, sdk == 31
                ? new Object[]{entry, row, "com.android.systemui.statusbar.RemoteInputController",
                        PendingIntent.class, boolean.class, boolean.class}
                : new Object[]{entry, row, PendingIntent.class, boolean.class, boolean.class});
        Method launch = NotificationPlatformAdapter.optional(statusBar, "startNotificationIntent", void.class, PendingIntent.class, Intent.class,
                entry, row, boolean.class, boolean.class);
        Class<?> rowType = CakeReflection.findClass(row, classLoader);
        Class<?> entryType = CakeReflection.findClass(entry, classLoader);
        List<HookTarget> targets = new ArrayList<>();
        List<Class<?>> callbacks = click == null || launch == null
                ? NotificationPlatformAdapter.callbacks(classLoader, statusBar.getName()) : List.of();
        if (click != null) targets.add(deoptimized(click, chain -> select(chain, sdk == 31 ? 3 : 2)));
        else {
            Method collapsed = NotificationPlatformAdapter.callback(callbacks, "run", void.class, new Class<?>[0],
                    statusBar, entryType, rowType, PendingIntent.class);
            targets.add(deoptimized(collapsed, chain -> selectCaptured(chain, entryType, rowType)));
        }
        Class<?> starter = CakeReflection.findClassIfExists(animatorName + "$PendingIntentStarter", classLoader);
        Method wrap = starter == null ? null : NotificationPlatformAdapter.optional(
                CakeReflection.findClass(animatorName, classLoader), "startPendingIntentWithAnimation",
                void.class, animatorName + "$Controller", boolean.class, String.class, starter);
        if (launch != null && wrap != null) {
            Method send = require(starter, "startPendingIntent", int.class, "android.view.RemoteAnimationAdapter");
            targets.add(deoptimized(launch, this::launch));
            targets.add(deoptimized(wrap, chain -> wrap(chain, starter, send)));
        } else {
            if (callbacks.isEmpty()) callbacks = NotificationPlatformAdapter.callbacks(classLoader, statusBar.getName());
            Method send = NotificationPlatformAdapter.callback(callbacks, "startPendingIntent", int.class,
                    new Class<?>[]{CakeReflection.findClass("android.view.RemoteAnimationAdapter", classLoader)},
                    statusBar, entryType, rowType, PendingIntent.class, Intent.class);
            targets.add(deoptimized(send, chain -> sendCaptured(chain, entryType, rowType)));
        }
        Class<?> am = CakeReflection.findClass("android.app.IActivityManager$Stub$Proxy", classLoader);
        Object[] args = sdk >= 34
                ? new Object[]{"android.app.IApplicationThread", "android.content.IIntentSender", IBinder.class,
                        int.class, Intent.class, String.class, "android.content.IIntentReceiver", String.class, Bundle.class}
                : new Object[]{"android.content.IIntentSender", IBinder.class, int.class, Intent.class,
                        String.class, "android.content.IIntentReceiver", String.class, Bundle.class};
        Method dispatch = require(am, "sendIntentSender", int.class, args);
        Class<?> atm = CakeReflection.findClass("android.app.IActivityTaskManager$Stub$Proxy", classLoader);
        Method dispatchAction = require(atm, "startActivityIntentSender", int.class,
                PendingIntentDispatchHook.activitySenderArgs());
        String handlerName = "com.android.systemui.statusbar.NotificationRemoteInputManager$ClickHandler";
        Class<?> handler = CakeReflection.findClass(handlerName, classLoader);
        Method handleClick = require(handler, "handleClick", boolean.class);
        Class<?> callback = CakeReflection.findClass("com.android.systemui.statusbar.phone.StatusBarRemoteInputCallback", classLoader);
        Method action = NotificationPlatformAdapter.optional(callback, "handleRemoteViewClick", boolean.class, sdk >= 35
                ? new Object[]{View.class, PendingIntent.class, boolean.class, Integer.class, handler}
                : new Object[]{View.class, PendingIntent.class, boolean.class, handler});
        Method challenge = require(callback, "startWorkChallengeIfNecessary", boolean.class,
                int.class, IntentSender.class, String.class);
        if (action == null) {
            action = require(callback, "handleRemoteViewClick", boolean.class, PendingIntent.class, boolean.class, Integer.class, handler);
            Class<?> manager = CakeReflection.findClass("com.android.systemui.statusbar.NotificationRemoteInputManager", classLoader);
            Class<?> interaction = CakeReflection.findField(manager, "mInteractionHandler").getType();
            Method onInteraction = require(interaction, "onInteraction", boolean.class, View.class, PendingIntent.class,
                    "android.widget.RemoteViews$RemoteResponse");
            targets.add(deoptimized(onInteraction, this::interact));
        }
        var actionField = CakeReflection.findFieldIfExists(CakeReflection.findClass(
                "com.android.systemui.statusbar.NotificationLockscreenUserManager", classLoader),
                "NOTIFICATION_UNLOCKED_BY_WORK_CHALLENGE_ACTION");
        // Public broadcast wire name; optimized SystemUI builds inline this constant.
        workChallengeAction = actionField == null ? "com.android.systemui.statusbar.work_challenge_unlocked_notification_action"
                : (String) CakeReflection.getStaticObjectField(actionField.getDeclaringClass(), actionField.getName());
        Class<?> ids = CakeReflection.findClass("com.android.internal.R$id", classLoader);
        int actionId = (int) CakeReflection.getStaticObjectField(ids, "notification_action_index_tag");
        int intentTag = (int) CakeReflection.getStaticObjectField(ids, "pending_intent_tag");
        Method sendPendingIntent = require(PendingIntent.class, "sendAndReturnResult", int.class, Context.class,
                int.class, Intent.class, PendingIntent.OnFinished.class, android.os.Handler.class, String.class, Bundle.class);
        Class<?> replyOwner = CakeReflection.findClass(sdk <= 32
                    ? "com.android.systemui.statusbar.policy.RemoteInputView"
                    : "com.android.systemui.statusbar.policy.RemoteInputViewControllerImpl", classLoader);
        replyMethod = NotificationPlatformAdapter.optional(replyOwner, "sendRemoteInput", void.class, sdk <= 32
                    ? new Object[]{Intent.class} : new Object[]{PendingIntent.class, Intent.class});
        if (replyMethod == null) {
            replyMethod = NotificationPlatformAdapter.callback(NotificationPlatformAdapter.callbacks(classLoader, replyOwner.getName()),
                    "run", void.class, new Class<?>[0], replyOwner);
            capturedReply = true;
            Class<?> controller = replyOwner;
            targets.add(deoptimized(sendPendingIntent, this::sendReply));
            targets.add(deoptimized(replyMethod, chain -> replyCaptured(chain, controller)));
        } else targets.add(deoptimized(replyMethod, chain -> reply(chain, sdk)));
        if (!XposedInstance.deoptimize(sendPendingIntent))
            throw new IllegalStateException("Notification click hook deopt failed");
        targets.add(target(dispatch, chain -> dispatch(chain, sdk >= 34 ? 1 : 0, sdk >= 34 ? 4 : 3, false)));
        targets.add(deoptimized(action, chain -> action(chain, rowType, handler, handleClick, actionId, intentTag, sdk)));
        targets.add(target(dispatchAction, chain -> dispatch(chain, 1, 3, true)));
        targets.add(deoptimized(challenge, this::challenge));
        requiredHandles = targets.size();
        return targets.toArray(HookTarget[]::new);
    }

    @Override protected void onHooked() {
        if (getInstalledHandleCount() != requiredHandles) { unhook(); return; }
        ready = isActive();
        android.util.Log.i("Cirno.Notification", "Installed notification sources: " + requiredHandles
                + ", capturedReply=" + capturedReply);
    }

    @Override protected void onUnhooked() { ready = false; workChallenge = null; }

    @Override protected boolean isReady() { return ready; }

    private Object selectCaptured(Chain chain, Class<?> entry, Class<?> row) throws Throwable {
        if (!ready) return chain.proceed();
        workChallenge = null;
        Selection next = null;
        try {
            Object callback = chain.getThisObject();
            next = new Selection(captured(callback, entry), captured(callback, row), captured(callback, PendingIntent.class));
        } catch (ReflectiveOperationException | RuntimeException ignored) { /* original callback remains authoritative */ }
        Selection previous = selected.get();
        set(selected, next);
        try { return chain.proceed(); }
        finally { set(selected, previous); }
    }

    private Object sendCaptured(Chain chain, Class<?> entry, Class<?> row) throws Throwable {
        Click next = null;
        if (ready) try {
            Object callback = chain.getThisObject();
            Object record = captured(callback, entry);
            View view = (View) captured(callback, row);
            PendingIntent pi = (PendingIntent) captured(callback, PendingIntent.class);
            StatusBarNotification sbn = sbn(record);
            var notification = sbn.getNotification();
            PendingIntent selected = notification.contentIntent != null ? notification.contentIntent : notification.fullScreenIntent;
            if (pi == selected && NotificationPlatformAdapter.read(record, "getRow", "row", row) == view)
                next = click(view, sbn, pi, (Intent) captured(callback, Intent.class), InteractionProtocol.NOTIFICATION_BODY, -1);
        } catch (Throwable ignored) { /* unassociated captures never authorize a send */ }
        Click previous = sending.get();
        set(sending, next);
        try { return chain.proceed(); }
        finally { set(sending, previous); }
    }

    private Object interact(Chain chain) throws Throwable {
        View previous = interacting.get();
        set(interacting, ready && chain.getArgs().get(0) instanceof View view ? view : null);
        try { return chain.proceed(); }
        finally { set(interacting, previous); }
    }

    private Object replyCaptured(Chain chain, Class<?> controller) throws Throwable {
        ReplySelection next = null;
        if (ready) try {
            Object owner = captured(chain.getThisObject(), controller);
            next = new ReplySelection((View) CakeReflection.getObjectField(owner, "view"),
                    CakeReflection.getObjectField(owner, "entry"),
                    (PendingIntent) CakeReflection.getObjectField(owner, "pendingIntent"));
        } catch (Throwable ignored) { /* capture only, never call or retry the platform send */ }
        ReplySelection previous = replying.get();
        set(replying, next);
        try { return chain.proceed(); }
        finally { set(replying, previous); }
    }

    private Object sendReply(Chain chain) throws Throwable {
        ReplySelection source = replying.get();
        Click next = null;
        if (ready && source != null && source.intent() == chain.getThisObject()) try {
            next = replyClick(source.view(), source.entry(), source.intent(), (Intent) chain.getArgs().get(2));
        } catch (Throwable ignored) { /* original send proceeds without evidence */ }
        Click previous = sending.get();
        if (source != null) set(sending, next);
        try { return chain.proceed(); }
        finally { if (source != null) set(sending, previous); }
    }

    private static Object captured(Object callback, Class<?> type) throws IllegalAccessException {
        return NotificationPlatformAdapter.capture(callback.getClass(), type).get(callback);
    }

    private static StatusBarNotification sbn(Object entry) {
        return (StatusBarNotification) NotificationPlatformAdapter.read(entry, "getSbn", "mSbn", StatusBarNotification.class);
    }

    private StatusBarNotification rowNotification(Object row) {
        Class<?> entry = CakeReflection.findClass("com.android.systemui.statusbar.notification.collection.NotificationEntry", classLoader);
        Method getter = NotificationPlatformAdapter.optional(row.getClass(), "getEntry", entry);
        if (getter != null) return sbn(CakeReflection.callMethod(row, "getEntry", new Class<?>[0], new Object[0]));
        Field field = CakeReflection.findField(row.getClass(), "mEntryAdapter");
        if (!field.getType().getName().equals("com.android.systemui.statusbar.notification.collection.EntryAdapter"))
            throw new IllegalStateException("Unexpected row entry adapter: " + field);
        Object adapter = CakeReflection.getObjectField(row, field.getName());
        Method read = require(adapter.getClass(), "getSbn", StatusBarNotification.class);
        return (StatusBarNotification) CakeReflection.callMethod(adapter, read.getName(), new Class<?>[0], new Object[0]);
    }

    private Object select(Chain chain, int intentIndex) throws Throwable {
        if (!ready) return chain.proceed();
        workChallenge = null; // A new body click replaces the platform's single challenge PI.
        Selection next = null;
        try {
            var args = chain.getArgs();
            next = new Selection(args.get(0), args.get(1), args.get(intentIndex));
        } catch (RuntimeException ignored) { /* do not mark this launch */ }
        Selection previous = selected.get();
        set(selected, next);
        try { return chain.proceed(); }
        finally { set(selected, previous); }
    }

    private Object launch(Chain chain) throws Throwable {
        if (!ready) return chain.proceed();
        Click click = null;
        try {
            var args = chain.getArgs();
            Selection evidence = selected.get();
            if (evidence != null && evidence.entry() == args.get(2) && evidence.row() == args.get(3)
                    && evidence.intent() == args.get(0)) {
                var row = (android.view.View) args.get(3);
                var sbn = sbn(args.get(2));
                var pendingIntent = (PendingIntent) args.get(0);
                var notification = sbn.getNotification();
                PendingIntent selected = notification.contentIntent != null ? notification.contentIntent : notification.fullScreenIntent;
                if (pendingIntent == selected) {
                    click = click(row, sbn, pendingIntent, (Intent) args.get(1), InteractionProtocol.NOTIFICATION_BODY, -1);
                }
            }
        } catch (Throwable ignored) { /* platform still sends its original intent */ }
        Click previous = building.get();
        set(building, click);
        try { return chain.proceed(); }
        finally { set(building, previous); }
    }

    private Object challenge(Chain chain) throws Throwable {
        workChallenge = null;
        WorkChallenge candidate = null;
        if (ready) try {
            var args = chain.getArgs();
            Selection selection = selected.get();
            if (selection != null && selection.intent() instanceof PendingIntent pending
                    && args.get(1) instanceof IntentSender sender) {
                var sbn = sbn(selection.entry());
                IBinder target = ((IInterface) CakeReflection.callMethod(sender, "getTarget")).asBinder();
                if (sbn.getKey().equals(args.get(2)) && sbn.getUserId() == (int) args.get(0)
                        && ((IInterface) CakeReflection.callMethod(pending, "getTarget")).asBinder() == target) {
                    Object manager = CakeReflection.getObjectField(chain.getThisObject(), "mLockscreenUserManager");
                    Object receiver = CakeReflection.getObjectField(manager, "mBaseBroadcastReceiver");
                    Method receive = require(receiver.getClass(), "onReceive", void.class, Context.class, Intent.class);
                    if (isTargetHooked(receive) || (XposedInstance.deoptimize(receive)
                            && registerHook(receive, receive, (CakeHooker.ReplacementCallback) this::challengeResult) != null)) {
                        var context = (Context) CakeReflection.getObjectField(chain.getThisObject(), "mContext");
                        candidate = new WorkChallenge(receiver, new Click(context, sbn.getKey(), sbn.getPostTime(),
                                sbn.getUserId(), target, null, InteractionProtocol.NOTIFICATION_BODY, -1, new AtomicBoolean()));
                    }
                }
            }
        } catch (Throwable ignored) { /* no local challenge selection */ }
        Object result = chain.proceed();
        if (candidate != null && ready && Boolean.TRUE.equals(result)) workChallenge = candidate;
        return result;
    }

    private Object challengeResult(Chain chain) throws Throwable {
        Click next = null;
        if (ready) try {
            var intent = (Intent) chain.getArgs().get(1);
            if ("android.intent.action.USER_SWITCHED".equals(intent.getAction())
                    || "android.intent.action.USER_REMOVED".equals(intent.getAction()))
                workChallenge = null;
            WorkChallenge pending = workChallenge;
            if (pending != null && pending.receiver() == chain.getThisObject() && workChallengeAction.equals(intent.getAction())) {
                workChallenge = null;
                var sender = (IntentSender) intent.getParcelableExtra(Intent.EXTRA_INTENT);
                if (SystemClock.elapsedRealtime() < pending.expiresAt() && sender != null
                        && pending.click().key().equals(intent.getStringExtra(Intent.EXTRA_INDEX))
                        && ((IInterface) CakeReflection.callMethod(sender, "getTarget")).asBinder() == pending.click().sender()) {
                    var keyguard = pending.click().context().getSystemService(android.app.KeyguardManager.class);
                    if (keyguard != null && !Boolean.TRUE.equals(CakeReflection.callMethod(keyguard, "isDeviceLocked", pending.click().user())))
                        next = pending.click();
                }
            }
        } catch (Throwable ignored) { /* platform callback still runs */ }
        Click previous = sending.get();
        set(sending, next);
        try { return chain.proceed(); }
        finally { set(sending, previous); }
    }

    private Object wrap(Chain chain, Class<?> starter, Method method) throws Throwable {
        Click click = building.get();
        if (!ready || click == null) return chain.proceed();
        return wrap(chain, starter, method, click, 3);
    }

    private Object action(Chain chain, Class<?> rowType, Class<?> handler, Method method, int actionId,
            int intentTag, int sdk) throws Throwable {
        Click click = null;
        if (ready) try {
            var args = chain.getArgs();
            boolean hasView = chain.getExecutable().getParameterTypes()[0] == View.class;
            View view = hasView ? (View) args.get(0) : interacting.get();
            PendingIntent pi = (PendingIntent) args.get(hasView ? 1 : 0);
            if (view != null && pi != null) {
                var parent = view.getParent();
                while (parent != null && !rowType.isInstance(parent)) parent = parent.getParent();
                if (parent != null) {
                    var sbn = rowNotification(parent);
                    if (sbn != null) {
                        Object tag = view.getTag(actionId);
                        if (tag instanceof Integer index && (sdk < 35 || index.equals(args.get(hasView ? 3 : 2)))) {
                            var actions = sbn.getNotification().actions;
                            if (actions != null && index >= 0 && index < actions.length && actions[index] != null
                                    && pi.equals(actions[index].actionIntent))
                                click = click(view, sbn, pi, null, InteractionProtocol.NOTIFICATION_ACTION, index);
                        } else if (tag == null) {
                            boolean related = pi.equals(view.getTag(intentTag));
                            // RemoteViews collection clicks use the nearest AdapterView's
                            // template PI, rather than a direct pending_intent_tag on the item.
                            var ancestor = view.getParent();
                            for (int depth = 0; !related && ancestor != null && ancestor != parent && depth < 64; depth++) {
                                if (ancestor instanceof android.widget.AdapterView<?> adapter) {
                                    related = pi.equals(adapter.getTag());
                                    break;
                                }
                                ancestor = ancestor.getParent();
                            }
                            if (related) click = click(view, sbn, pi, null, InteractionProtocol.NOTIFICATION_REMOTE_VIEW, -1);
                        }
                    }
                }
            }
        } catch (Throwable ignored) { /* views which cannot be associated use the platform callback */ }
        return click == null ? chain.proceed() : wrap(chain, handler, method, click, chain.getArgs().size() - 1);
    }

    private static Click click(View view, StatusBarNotification sbn, PendingIntent pi, Intent fillIn, int source, int index) {
        var target = (IInterface) CakeReflection.callMethod(pi, "getTarget");
        return new Click(view.getContext(), sbn.getKey(), sbn.getPostTime(), sbn.getUserId(), target.asBinder(),
                fillIn, source, index, new AtomicBoolean());
    }

    private Object reply(Chain chain, int sdk) throws Throwable {
        Click click = null;
        if (ready) try {
            Object owner = chain.getThisObject();
            View view = sdk <= 32 ? (View) owner : (View) CakeReflection.getObjectField(owner, "view");
            Object entry = CakeReflection.getObjectField(owner, sdk <= 32 ? "mEntry" : "entry");
            PendingIntent pi = sdk <= 32 ? (PendingIntent) CakeReflection.getObjectField(owner, "mPendingIntent")
                    : (PendingIntent) chain.getArgs().get(0);
            Intent fill = (Intent) chain.getArgs().get(sdk <= 32 ? 0 : 1);
            click = replyClick(view, entry, pi, fill);
        } catch (Throwable ignored) { /* unknown reply evidence must not replace the platform send */ }
        Click previous = sending.get();
        set(sending, click);
        // Bouncer cancellation never reaches dispatch and therefore never prepares an operation.
        try { return chain.proceed(); }
        finally { set(sending, previous); }
    }

    private static Click replyClick(View view, Object entry, PendingIntent pi, Intent fill) {
        var sbn = sbn(entry);
        var actions = sbn.getNotification().actions;
        if (view != null && pi != null && fill != null && actions != null) {
            for (int i = 0; i < actions.length; i++) {
                var action = actions[i];
                if (action != null && pi.equals(action.actionIntent) && action.getRemoteInputs() != null
                        && action.getRemoteInputs().length > 0)
                    return click(view, sbn, pi, fill, InteractionProtocol.NOTIFICATION_REPLY, i);
            }
        }
        return null;
    }

    private Object wrap(Chain chain, Class<?> starter, Method method, Click click, int index) throws Throwable {
        Object[] args = null;
        try {
            Object original = chain.getArgs().get(index);
            if (starter.isInstance(original)) {
                Object wrapper = Proxy.newProxyInstance(starter.getClassLoader(), new Class<?>[]{starter},
                        (proxy, called, values) -> withClick(click, method, original, called, values));
                args = chain.getArgs().toArray();
                args[index] = wrapper;
            }
        } catch (RuntimeException | LinkageError ignored) { /* original callback remains usable */ }
        return args == null ? chain.proceed() : chain.proceed(args);
    }

    private Object withClick(Click click, Method send, Object original, Method called, Object[] values) throws Throwable {
        Click previous = sending.get();
        set(sending, ready && send.equals(called) ? click : null);
        try { return called.invoke(original, values); }
        catch (InvocationTargetException e) { throw e.getCause(); }
        finally { set(sending, previous); }
    }

    private Object dispatch(Chain chain, int senderIndex, int fillIndex, boolean remoteViewTransport) throws Throwable {
        Click click = sending.get();
        if (!ready || click == null || remoteViewTransport != (click.challengeTransport()
                || InteractionProtocol.usesActivitySender(click.source())))
            return chain.proceed();
        Prepared prepared = null;
        Object[] forwarded = null;
        try {
            var args = chain.getArgs();
            if (args.get(senderIndex) instanceof IInterface target && target.asBinder() == click.sender()
                    && (remoteViewTransport ? (int) args.get(8) == 0 && (int) args.get(9) == 0
                            : args.get(fillIndex) == click.fillIn()) && click.used().compareAndSet(false, true)) {
                int optionsIndex = args.size() - 1;
                var options = (Bundle) args.get(optionsIndex);
                prepared = prepare(click, (Intent) args.get(fillIndex), (String) args.get(fillIndex + 1), options);
                if (ready && prepared != null) {
                    Bundle copy = options == null ? new Bundle() : new Bundle(options);
                    copy.putBinder(InteractionProtocol.SEND_MARKER, prepared.token());
                    if (options == null) copy.putBoolean(InteractionProtocol.NULL_SEND_OPTIONS, true);
                    forwarded = args.toArray();
                    forwarded[optionsIndex] = copy;
                }
            }
        } catch (Throwable ignored) { /* unsupported input uses original platform dispatch */ }
        try { return forwarded == null ? chain.proceed() : chain.proceed(forwarded); }
        finally {
            if (prepared != null) {
                try { prepared.connection().api().finish(prepared.connection().token(), prepared.token(), 0); }
                catch (Throwable ignored) { /* server independently expires the token */ }
            }
        }
    }

    private Prepared prepare(Click click, Intent fill, String type, Bundle options) throws android.os.RemoteException {
        var current = SystemUiInteractionClient.connect(click.context(), click.source());
        if (!ready || current == null) return null;
        Bundle request = new Bundle();
        request.putInt(InteractionProtocol.SOURCE, click.source());
        request.putInt(InteractionProtocol.ACTION_INDEX, click.actionIndex());
        request.putString(InteractionProtocol.NOTIFICATION_KEY, click.key());
        request.putLong(InteractionProtocol.POST_TIME, click.postTime());
        request.putInt(InteractionProtocol.USER_ID, click.user());
        request.putBinder(InteractionProtocol.PENDING_INTENT, click.sender());
        request.putParcelable(InteractionProtocol.FILL_IN, NotificationIntents.routingCopy(fill));
        request.putString(InteractionProtocol.RESOLVED_TYPE, type);
        request.putInt(InteractionProtocol.LAUNCH_FLAGS, InteractionProtocol.launchFlags(options));
        request.putBoolean(InteractionProtocol.WORK_CHALLENGE, click.challengeTransport());
        Bundle result = current.api().prepare(current.token(), request);
        if (result == null || result.getLong(InteractionProtocol.SERVER_EPOCH) != current.epoch()
                || result.getInt(InteractionProtocol.STATUS, -1) == InteractionProtocol.NOT_READY) {
            SystemUiInteractionClient.invalidate(current);
            return null;
        }
        if (result.getInt(InteractionProtocol.STATUS, -1) != InteractionProtocol.READY) return null;
        IBinder token = result.getBinder(InteractionProtocol.OPERATION);
        return token == null ? null : new Prepared(current, token);
    }

    private static <T> void set(ThreadLocal<T> local, T value) {
        if (value == null) local.remove();
        else local.set(value);
    }

    private static HookTarget target(Method method, CakeHooker.ReplacementCallback callback) {
        return HookTarget.resolve(method.getName(), ignored -> List.of(method), ignored -> callback);
    }

    private static HookTarget deoptimized(Method method, CakeHooker.ReplacementCallback callback) {
        if (!XposedInstance.deoptimize(method)) throw new IllegalStateException("Notification deopt failed: " + method);
        return target(method, callback);
    }

    private static Method require(Class<?> owner, String name, Class<?> returns, Object... args) {
        Method method = CakeReflection.findMethodExact(owner, name, args);
        if (method.getReturnType() != returns) throw new IllegalStateException("Unexpected return: " + method);
        return method;
    }

    private record Click(Context context, String key, long postTime, int user, IBinder sender, Intent fillIn,
                         int source, int actionIndex, AtomicBoolean used, boolean challengeTransport) {
        Click(Context context, String key, long postTime, int user, IBinder sender, Intent fillIn,
                int source, int actionIndex, AtomicBoolean used) {
            this(context, key, postTime, user, sender, fillIn, source, actionIndex, used, false);
        }
    }
    private record WorkChallenge(Object receiver, Click click, long expiresAt) {
        WorkChallenge(Object receiver, Click click) {
            this(receiver, new Click(click.context(), click.key(), click.postTime(), click.user(), click.sender(), click.fillIn(),
                    click.source(), click.actionIndex(), click.used(), true), SystemClock.elapsedRealtime() + 120_000L);
        }
    }
    private record Selection(Object entry, Object row, Object intent) {}
    private record ReplySelection(View view, Object entry, PendingIntent intent) {}
    private record Prepared(SystemUiInteractionClient.Connection connection, IBinder token) {}
}
