package nep.timeline.cirno.hooks.systemui;

import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Binder;
import android.os.Build;
import android.os.Bundle;
import android.os.IBinder;
import android.os.IInterface;
import android.os.SystemClock;
import android.service.notification.StatusBarNotification;
import android.view.View;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import io.github.libxposed.api.XposedInterface.Chain;
import nep.timeline.cirno.binder.IHookInteractionService;
import nep.timeline.cirno.binder.InteractionProtocol;
import nep.timeline.cirno.framework.HookTarget;
import nep.timeline.cirno.framework.MethodHook;
import nep.timeline.cirno.framework.XposedInstance;
import nep.timeline.cirno.hooks.android.intent.PendingIntentDispatchHook;
import nep.timeline.cirno.reflect.CakeHooker;
import nep.timeline.cirno.reflect.CakeReflection;

/** Carries a notification click only to the platform callback that sends its PendingIntent. */
public final class NotificationInteractionHook extends MethodHook {
    private static final Uri PROVIDER = Uri.parse("content://nep.timeline.cirno.binder");
    private final ThreadLocal<Click> building = new ThreadLocal<>();
    private final ThreadLocal<Click> sending = new ThreadLocal<>();
    private final ThreadLocal<Selection> selected = new ThreadLocal<>();
    private final IBinder deathToken = new Binder();
    private final long epoch = SystemClock.elapsedRealtimeNanos();
    private volatile boolean ready;
    private volatile Connection connection;

    public NotificationInteractionHook(ClassLoader loader) { super(loader); }

    @Override protected HookTarget[] getTargets() {
        int sdk = Build.VERSION.SDK_INT;
        if (sdk < 31 || sdk > 36) return new HookTarget[0];
        String animatorName = "com.android.systemui.animation.Activity" + (sdk >= 35 ? "Transition" : "Launch") + "Animator";
        Class<?> starter = CakeReflection.findClass(animatorName + "$PendingIntentStarter", classLoader);
        Method send = require(starter, "startPendingIntent", int.class, "android.view.RemoteAnimationAdapter");
        Method wrap = require(CakeReflection.findClass(animatorName, classLoader), "startPendingIntentWithAnimation",
                void.class, animatorName + "$Controller", boolean.class, String.class, starter);
        Class<?> statusBar = CakeReflection.findClass(
                "com.android.systemui.statusbar.phone.StatusBarNotificationActivityStarter", classLoader);
        String entry = "com.android.systemui.statusbar.notification.collection.NotificationEntry";
        String row = "com.android.systemui.statusbar.notification.row.ExpandableNotificationRow";
        Method click = require(statusBar, "handleNotificationClickAfterPanelCollapsed", void.class, sdk == 31
                ? new Object[]{entry, row, "com.android.systemui.statusbar.RemoteInputController",
                        PendingIntent.class, boolean.class, boolean.class}
                : new Object[]{entry, row, PendingIntent.class, boolean.class, boolean.class});
        Method launch = require(statusBar, "startNotificationIntent", void.class, PendingIntent.class, Intent.class,
                entry, row, boolean.class, boolean.class);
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
        Method action = require(callback, "handleRemoteViewClick", boolean.class, sdk >= 35
                ? new Object[]{View.class, PendingIntent.class, boolean.class, Integer.class, handler}
                : new Object[]{View.class, PendingIntent.class, boolean.class, handler});
        Class<?> rowType = CakeReflection.findClass(row, classLoader);
        Class<?> ids = CakeReflection.findClass("com.android.internal.R$id", classLoader);
        int actionId = (int) CakeReflection.getStaticObjectField(ids, "notification_action_index_tag");
        int intentTag = (int) CakeReflection.getStaticObjectField(ids, "pending_intent_tag");
        Method sendPendingIntent = require(PendingIntent.class, "sendAndReturnResult", int.class, Context.class,
                int.class, Intent.class, PendingIntent.OnFinished.class, android.os.Handler.class, String.class, Bundle.class);
        if (!XposedInstance.deoptimize(click) || !XposedInstance.deoptimize(launch) || !XposedInstance.deoptimize(wrap)
                || !XposedInstance.deoptimize(sendPendingIntent) || !XposedInstance.deoptimize(action))
            throw new IllegalStateException("Notification click hook deopt failed");
        return new HookTarget[]{target(click, chain -> select(chain, sdk == 31 ? 3 : 2)),
                target(launch, this::launch), target(wrap, chain -> wrap(chain, starter, send)),
                target(dispatch, chain -> dispatch(chain, sdk >= 34 ? 1 : 0, sdk >= 34 ? 4 : 3, false)),
                target(action, chain -> action(chain, rowType, handler, handleClick, actionId, intentTag, sdk)),
                target(dispatchAction, chain -> dispatch(chain, 1, 3, true))};
    }

    @Override protected void onHooked() {
        if (getInstalledHandleCount() == 6) ready = true;
        else unhook();
    }

    @Override protected void onUnhooked() { ready = false; connection = null; }

    private Object select(Chain chain, int intentIndex) throws Throwable {
        if (!ready) return chain.proceed();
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
                    && evidence.intent() == args.get(0) && Boolean.TRUE.equals(args.get(5))) {
                var row = (android.view.View) args.get(3);
                var sbn = (StatusBarNotification) CakeReflection.callMethod(args.get(2), "getSbn");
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
            View view = (View) args.get(0);
            PendingIntent pi = (PendingIntent) args.get(1);
            if (view != null && pi != null && pi.isActivity()) {
                var parent = view.getParent();
                while (parent != null && !rowType.isInstance(parent)) parent = parent.getParent();
                if (parent != null) {
                    Object entry = CakeReflection.callMethod(parent, "getEntry");
                    if (entry != null) {
                        var sbn = (StatusBarNotification) CakeReflection.callMethod(entry, "getSbn");
                        Object tag = view.getTag(actionId);
                        if (tag instanceof Integer index && (sdk < 35 || index.equals(args.get(3)))) {
                            var actions = sbn.getNotification().actions;
                            if (actions != null && index >= 0 && index < actions.length && actions[index] != null
                                    && pi.equals(actions[index].actionIntent))
                                click = click(view, sbn, pi, null, InteractionProtocol.NOTIFICATION_ACTION, index);
                        } else if (tag == null && pi.equals(view.getTag(intentTag))) {
                            click = click(view, sbn, pi, null, InteractionProtocol.NOTIFICATION_REMOTE_VIEW, -1);
                        }
                    }
                }
            }
        } catch (Throwable ignored) { /* views which cannot be associated use the platform callback */ }
        return click == null ? chain.proceed() : wrap(chain, handler, method, click, sdk >= 35 ? 4 : 3);
    }

    private static Click click(View view, StatusBarNotification sbn, PendingIntent pi, Intent fillIn, int source, int index) {
        var target = (IInterface) CakeReflection.callMethod(pi, "getTarget");
        return new Click(view.getContext(), sbn.getKey(), sbn.getPostTime(), sbn.getUserId(), target.asBinder(),
                fillIn, source, index, new AtomicBoolean());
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
        if (!ready || click == null || remoteViewTransport == (click.source() == InteractionProtocol.NOTIFICATION_BODY))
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
                if (options != null) prepared = prepare(click, (Intent) args.get(fillIndex), (String) args.get(fillIndex + 1), options);
                if (ready && prepared != null) {
                    Bundle copy = new Bundle(options);
                    copy.putBinder(InteractionProtocol.SEND_MARKER, prepared.token());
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
        Connection current = connection;
        if (current == null || !current.api().asBinder().isBinderAlive()) {
            Bundle lookup = click.context().getContentResolver().call(PROVIDER, InteractionProtocol.GET_METHOD, null, null);
            if (lookup == null || !ready) return null;
            IHookInteractionService api = IHookInteractionService.Stub.asInterface(lookup.getBinder(InteractionProtocol.BINDER_KEY));
            if (api == null) return null;
            Bundle hello = api.handshake(InteractionProtocol.VERSION, epoch, deathToken);
            if (hello == null || hello.getInt(InteractionProtocol.STATUS, -1) != InteractionProtocol.READY
                    || hello.getInt(InteractionProtocol.PROTOCOL_VERSION, -1) != InteractionProtocol.VERSION
                    || (hello.getInt(InteractionProtocol.CAPABILITIES) & click.source()) == 0
                    || !ready) return null;
            IBinder session = hello.getBinder(InteractionProtocol.SESSION);
            if (session == null) return null;
            current = new Connection(api, session, hello.getLong(InteractionProtocol.SERVER_EPOCH));
            connection = current;
        }
        Bundle request = new Bundle();
        request.putInt(InteractionProtocol.SOURCE, click.source());
        request.putInt(InteractionProtocol.ACTION_INDEX, click.actionIndex());
        request.putString(InteractionProtocol.NOTIFICATION_KEY, click.key());
        request.putLong(InteractionProtocol.POST_TIME, click.postTime());
        request.putInt(InteractionProtocol.USER_ID, click.user());
        request.putBinder(InteractionProtocol.PENDING_INTENT, click.sender());
        if (fill != null && fill.getSelector() != null) return null;
        request.putParcelable(InteractionProtocol.FILL_IN,
                fill == null ? null : fill.cloneFilter().setFlags(fill.getFlags()));
        request.putString(InteractionProtocol.RESOLVED_TYPE, type);
        request.putInt(InteractionProtocol.LAUNCH_FLAGS, InteractionProtocol.launchFlags(options));
        Bundle result = current.api().prepare(current.token(), request);
        if (result == null || result.getLong(InteractionProtocol.SERVER_EPOCH) != current.epoch()
                || result.getInt(InteractionProtocol.STATUS, -1) != InteractionProtocol.READY) {
            if (connection == current) connection = null;
            return null;
        }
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

    private static Method require(Class<?> owner, String name, Class<?> returns, Object... args) {
        Method method = CakeReflection.findMethodExact(owner, name, args);
        if (method.getReturnType() != returns) throw new IllegalStateException("Unexpected return: " + method);
        return method;
    }

    private record Click(Context context, String key, long postTime, int user, IBinder sender, Intent fillIn,
                         int source, int actionIndex, AtomicBoolean used) {}
    private record Selection(Object entry, Object row, Object intent) {}
    private record Connection(IHookInteractionService api, IBinder token, long epoch) {}
    private record Prepared(Connection connection, IBinder token) {}
}
