package nep.timeline.cirno.hooks.systemui.tile;

import android.content.Intent;
import android.content.ComponentName;
import android.content.Context;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.UserHandle;
import android.os.SystemClock;
import android.app.PendingIntent;
import android.os.IInterface;

import java.lang.reflect.Method;
import java.util.List;
import java.util.IdentityHashMap;
import java.lang.reflect.Proxy;
import java.lang.reflect.InvocationTargetException;
import java.util.function.BooleanSupplier;

import io.github.libxposed.api.XposedInterface.Chain;
import nep.timeline.cirno.binder.InteractionProtocol;
import nep.timeline.cirno.framework.HookTarget;
import nep.timeline.cirno.framework.MethodHook;
import nep.timeline.cirno.framework.XposedInstance;
import nep.timeline.cirno.hooks.systemui.SystemUiInteractionClient;
import nep.timeline.cirno.reflect.CakeHooker;
import nep.timeline.cirno.reflect.CakeReflection;

/** Adds a one-use, exact-component result marker to real QS tile service binds only. */
public final class TileInteractionHook extends MethodHook {
    private static final String OWNER = "com.android.systemui.qs.external.TileLifecycleManager";
    private volatile boolean ready;
    private final TileDeferredBindings deferred = new TileDeferredBindings();
    private final TileBindDispatch bindDispatch = new TileBindDispatch();
    private final java.util.WeakHashMap<Object, java.lang.ref.WeakReference<Object>> tileViews = new java.util.WeakHashMap<>();
    private final ThreadLocal<Click> buildingClick = new ThreadLocal<>();
    private final ThreadLocal<Click> deliveringClick = new ThreadLocal<>();
    private final ThreadLocal<ClickDrain> drainingClick = new ThreadLocal<>();
    private final IdentityHashMap<Object, Click> clicks = new IdentityHashMap<>();
    private final ThreadLocal<Click> activityClick = new ThreadLocal<>();
    private final ThreadLocal<Object> activityExecutor = new ThreadLocal<>();
    private final ThreadLocal<Click> bindingClick = new ThreadLocal<>();
    private final ThreadLocal<Object> bindingExecutor = new ThreadLocal<>();
    private int targetCount;
    private int onClickMessage;
    private Class<?> tileServicesClass;
    private String platformServiceKey;

    private record ClickDrain(Click source) {}

    private static final class Click {
        final Object manager;
        final ComponentName component;
        final int user;
        final Context context;
        final IBinder dialog, managerToken;
        final SystemUiInteractionClient.Connection connection;
        IBinder nonce, operation;
        long expiresAt;
        IBinder sender;
        Object uiHandler;
        boolean queued; // guarded by clicks; only set after the platform queues MSG_ON_CLICK
        boolean bindAttempted; // guarded by clicks; no retry of an actual failed click bind
        Click(Object manager, ComponentName component, int user, Context context, IBinder dialog,
                IBinder managerToken, SystemUiInteractionClient.Connection connection) {
            this.manager = manager; this.component = component; this.user = user; this.context = context;
            this.dialog = dialog; this.managerToken = managerToken; this.connection = connection;
        }
        Bundle request(int source) {
            Bundle request = new Bundle();
            request.putInt(InteractionProtocol.SOURCE, source);
            request.putParcelable(InteractionProtocol.TILE_COMPONENT, component);
            request.putInt(InteractionProtocol.USER_ID, user);
            request.putBinder(InteractionProtocol.TILE_DIALOG, dialog);
            request.putBinder(InteractionProtocol.TILE_MANAGER, managerToken);
            request.putBinder(InteractionProtocol.TILE_NONCE, nonce);
            request.putBinder(InteractionProtocol.OPERATION, operation);
            request.putBinder(InteractionProtocol.PENDING_INTENT, sender);
            return request;
        }
    }

    public TileInteractionHook(ClassLoader loader) { super(loader); }

    @Override protected HookTarget[] getTargets() {
        int sdk = Build.VERSION.SDK_INT;
        if (sdk < 31 || sdk > 36) return new HookTarget[0];
        Class<?> owner = CakeReflection.findClass(OWNER, classLoader);
        tileServicesClass = CakeReflection.findClass("com.android.systemui.qs.external.TileServices", classLoader);
        requireField(tileServicesClass, "mServices", android.util.ArrayMap.class);
        platformServiceKey = (String) CakeReflection.getStaticObjectField(android.service.quicksettings.TileService.class, "EXTRA_SERVICE");
        requireField(owner, "mIntent", Intent.class);
        requireField(owner, "mUser", UserHandle.class);
        requireField(owner, "mToken", IBinder.class);
        requireField(owner, "mHandler", Handler.class);
        requireField(owner, "mBound", sdk <= 33 ? boolean.class : java.util.concurrent.atomic.AtomicBoolean.class);
        requireField(owner, "mIsBound", sdk <= 33 ? boolean.class : java.util.concurrent.atomic.AtomicBoolean.class);
        requireField(owner, "mUnbindImmediate", sdk <= 33 ? boolean.class : java.util.concurrent.atomic.AtomicBoolean.class);
        if (sdk >= 34) requireField(owner, "mExecutor",
                CakeReflection.findClass("com.android.systemui.util.concurrency.DelayableExecutor", classLoader));
        requireField(owner, sdk <= 34 ? "mWrapper" : "mOptionalWrapper", sdk <= 34
                ? CakeReflection.findClass("com.android.systemui.qs.external.QSTileServiceWrapper", classLoader)
                : java.util.Optional.class);
        Method setBind = checked(owner, "setBindService", void.class, boolean.class);
        Method lifecycle = sdk <= 33 ? setBind : checked(owner, "bindServices", boolean.class);
        Class<?> contextImpl = CakeReflection.findClass("android.app.ContextImpl", null);
        Method contextBind = checked(contextImpl, "bindServiceAsUser", boolean.class, Intent.class,
                android.content.ServiceConnection.class, int.class, UserHandle.class);
        Class<?> wrapper = CakeReflection.findClass("android.content.ContextWrapper", null);
        checked(wrapper, "bindServiceAsUser", boolean.class, Intent.class,
                android.content.ServiceConnection.class, int.class, UserHandle.class);
        Method destroy = checked(owner, "handleDestroy", void.class);
        Method change = checked(owner, "onReceive", void.class, Context.class, Intent.class);
        Class<?> serviceManager = CakeReflection.findClass("com.android.systemui.qs.external.TileServiceManager", classLoader);
        requireField(serviceManager, "mStateManager", owner);
        checked(serviceManager, "bindService", void.class);
        Class<?> custom = CakeReflection.findClass("com.android.systemui.qs.external.CustomTile", classLoader);
        requireField(custom, "mTile", android.service.quicksettings.Tile.class);
        requireField(custom, "mComponent", ComponentName.class);
        requireField(custom, "mUser", int.class);
        requireField(custom, "mToken", IBinder.class);
        requireField(custom, "mUserContext", Context.class);
        requireField(custom, "mServiceManager", serviceManager);
        requireField(custom, "mService", CakeReflection.findClass("android.service.quicksettings.IQSTileService", null));
        Method click = CakeReflection.findMethodExact(custom, "handleClick", sdk <= 34 ? android.view.View.class
                : CakeReflection.findClass("com.android.systemui.animation.Expandable", classLoader));
        Class<?> view = CakeReflection.findClass("com.android.systemui.qs.tileimpl.QSTileViewImpl", classLoader);
        Class<?> qsTile = CakeReflection.findClass("com.android.systemui.plugins.qs.QSTile", classLoader);
        Method initView = checked(view, "init", void.class, qsTile);
        Method updateView = checked(view, "handleStateChanged", void.class,
                CakeReflection.findClass(qsTile.getName() + "$State", classLoader));
        Class<?> record = CakeReflection.findClass("com.android.systemui.qs.QSPanelControllerBase$TileRecord", classLoader);
        requireField(record, "tile", qsTile);
        requireField(record, "tileView", CakeReflection.findClass("com.android.systemui.plugins.qs.QSTileView", classLoader));
        Method draw = checked(CakeReflection.findClass("com.android.systemui.qs.QSPanel", classLoader), "drawTile", void.class,
                record, CakeReflection.findClass(qsTile.getName() + "$State", classLoader));
        checked(custom, "isAvailable", boolean.class);
        checked(serviceManager, "hasPendingBind", boolean.class);
        Method add = CakeReflection.findMethodExact(CakeReflection.findClass("android.view.IWindowManager$Stub$Proxy", null),
                "addWindowToken", IBinder.class, int.class, int.class, Bundle.class);
        Method onClick = CakeReflection.findMethodExact(owner, "onClick", IBinder.class);
        Method queue = checked(owner, "queueMessage", void.class, int.class);
        Method drain = checked(owner, "handlePendingMessages", void.class);
        checked(owner, "onServiceConnected", void.class, ComponentName.class, IBinder.class);
        onClickMessage = (int) CakeReflection.getStaticObjectField(owner, "MSG_ON_CLICK");
        Method sendClick = CakeReflection.findMethodExact(CakeReflection.findClass(
                "com.android.systemui.qs.external.QSTileServiceWrapper", classLoader), "onClick", IBinder.class);
        if (click.getReturnType() != void.class || add.getReturnType() != void.class
                || onClick.getReturnType() != void.class || sendClick.getReturnType() != boolean.class)
            throw new IllegalStateException("Tile click contract unavailable");
        for (Method method : new Method[]{click, add, onClick, sendClick})
            if (!XposedInstance.deoptimize(method)) throw new IllegalStateException("Tile click deopt failed");
        var targets = new java.util.ArrayList<>(List.of(hook(lifecycle, this::bind), hook(contextBind, this::contextBind),
                hook(destroy, this::invalidate), hook(change, this::invalidate), hook(click, this::click),
                hook(add, this::addWindow), hook(onClick, this::onClick), hook(sendClick, this::sendClick),
                hook(queue, this::queueClick), hook(drain, this::drainClicks),
                hook(initView, this::initView), hook(draw, this::drawTile), hook(updateView, this::updateView)));
        if (sdk >= 34) {
            targets.add(hook(checked(owner, "executeSetBindService", void.class, boolean.class), this::scheduleBind));
            Method launch = checked(custom, "startActivityAndCollapse", void.class, PendingIntent.class);
            targets.add(hook(launch, this::activity));
            targets.add(hook(checked(android.os.Handler.class, "post", boolean.class, Runnable.class), chain -> post(chain, 0, false)));
            Class<?> executor = CakeReflection.findClass("com.android.systemui.util.concurrency.ExecutorImpl", classLoader);
            targets.add(hook(checked(executor, "execute", void.class, Runnable.class), chain -> post(chain, 0, true)));
            targets.add(hook(checked(executor, "executeDelayed", Runnable.class, Runnable.class, long.class,
                    java.util.concurrent.TimeUnit.class), chain -> post(chain, 0, true)));
            Class<?> animator = CakeReflection.findClass("com.android.systemui.animation.Activity"
                    + (sdk >= 35 ? "Transition" : "Launch") + "Animator", classLoader);
            Class<?> controller = CakeReflection.findClass(animator.getName() + "$Controller", classLoader);
            Class<?> starter = CakeReflection.findClass(animator.getName() + "$PendingIntentStarter", classLoader);
            Method wrap = checked(animator, "startPendingIntentWithAnimation", void.class, sdk == 34
                    ? new Object[]{controller, boolean.class, String.class, starter}
                    : new Object[]{controller, boolean.class, String.class, boolean.class, starter});
            targets.add(hook(wrap, chain -> animator(chain, starter, sdk == 34 ? 3 : 4)));
            String name = activityStarterClass(sdk, () -> {
                Object enabled = CakeReflection.callStaticMethod(CakeReflection.findClass(
                        "com.android.systemui.scene.shared.flag.SceneContainerFlag", classLoader), "isEnabled");
                if (!(enabled instanceof Boolean)) throw new IllegalStateException("Unknown scene container flag");
                return (boolean) enabled;
            });
            Class<?> internal = CakeReflection.findClass(name, classLoader);
            Object[] startArgs = sdk == 34 ? new Object[]{PendingIntent.class, Runnable.class, android.view.View.class, controller}
                    : sdk == 35 ? new Object[]{PendingIntent.class, boolean.class, Runnable.class, android.view.View.class,
                            controller, boolean.class, boolean.class, Intent.class, Bundle.class}
                    : new Object[]{PendingIntent.class, boolean.class, Runnable.class, android.view.View.class,
                            controller, boolean.class, boolean.class, Intent.class, Bundle.class, String.class};
            targets.add(hook(checked(internal, "startPendingIntentDismissingKeyguard", void.class, startArgs), this::activityStarter));
            targets.add(hook(checked(internal, "executeRunnableDismissingKeyguard", void.class, Runnable.class,
                    Runnable.class, boolean.class, boolean.class, boolean.class, boolean.class, String.class), this::dismiss));
            Class<?> proxy = CakeReflection.findClass("android.app.IActivityManager$Stub$Proxy", null);
            targets.add(hook(checked(proxy, "sendIntentSender", int.class, "android.app.IApplicationThread",
                    "android.content.IIntentSender", IBinder.class, int.class, Intent.class, String.class,
                    "android.content.IIntentReceiver", String.class, Bundle.class), this::sendActivity));
        }
        targetCount = targets.size();
        return targets.toArray(new HookTarget[0]);
    }

    static String activityStarterClass(int sdk, BooleanSupplier sceneEnabled) {
        String phone = "com.android.systemui.statusbar.phone.";
        if (sdk == 34) return phone + "ActivityStarterImpl$ActivityStarterInternal";
        if (sdk == 35) return phone + "LegacyActivityStarterInternalImpl";
        if (sdk == 36) return phone + (sceneEnabled.getAsBoolean()
                ? "ActivityStarterInternalImpl" : "LegacyActivityStarterInternalImpl");
        throw new IllegalArgumentException("Unverified tile Activity starter SDK " + sdk);
    }

    @Override protected void onHooked() {
        if (getInstalledHandleCount() != targetCount) {
            nep.timeline.cirno.log.Log.e("TileInteractionHook 必需入口安装不完整: "
                    + getInstalledHandleCount() + "/" + targetCount);
            unhook();
            return;
        }
        ready = isActive();
    }

    @Override protected boolean isReady() { return ready; }

    @Override protected void onUnhooked() {
        ready = false;
        deferred.clear();
        bindDispatch.drain().forEach((manager, ticket) -> {
            try { ((Handler) CakeReflection.getObjectField(manager, "mHandler")).removeCallbacksAndMessages(ticket); }
            catch (Throwable ignored) { /* stale work also checks ready */ }
        });
        synchronized (tileViews) {
            tileViews.forEach((view, reference) -> {
                Object tile = reference.get();
                if (tile != null) ((android.view.View) view).post(() -> {
                    try { CakeReflection.callMethod(view, "onStateChanged", CakeReflection.callMethod(tile, "getState")); }
                    catch (Throwable ignored) { /* destroyed view no longer has an owner */ }
                });
            });
            tileViews.clear();
        }
        java.util.ArrayList<Click> old;
        synchronized (clicks) { old = new java.util.ArrayList<>(clicks.values()); clicks.clear(); }
        old.forEach(this::cancel);
    }

    private Object invalidate(Chain chain) throws Throwable {
        deferred.remove(chain.getThisObject());
        cancelDispatch(chain.getThisObject());
        Click click;
        synchronized (clicks) { click = clicks.remove(chain.getThisObject()); }
        if (click != null) try {
            // TileServices.freeService/destroy may still hold its services monitor.
            ((Handler) CakeReflection.getObjectField(click.manager, "mHandler")).post(() -> cancel(click));
        } catch (Throwable ignored) { /* server expiry still revokes it */ }
        return chain.proceed();
    }

    private Object initView(Chain chain) throws Throwable {
        Object result = chain.proceed();
        rememberView(chain.getThisObject(), chain.getArgs().get(0));
        return result;
    }

    private Object drawTile(Chain chain) throws Throwable {
        try {
            Object record = chain.getArgs().get(0);
            rememberView(CakeReflection.getObjectField(record, "tileView"), CakeReflection.getObjectField(record, "tile"));
        } catch (Throwable ignored) { /* unknown records do not gain a click path */ }
        return chain.proceed();
    }

    private void rememberView(Object view, Object tile) {
        if (ready) try {
            synchronized (tileViews) {
                tileViews.remove(view);
                if (tile != null && tile.getClass().getName().equals("com.android.systemui.qs.external.CustomTile"))
                    tileViews.put(view, new java.lang.ref.WeakReference<>(tile));
            }
        } catch (Throwable ignored) { /* unknown views keep platform behavior */ }
    }

    private Object updateView(Chain chain) throws Throwable {
        Object result = chain.proceed();
        if (ready) try {
            Object tile;
            synchronized (tileViews) {
                var reference = tileViews.get(chain.getThisObject());
                tile = reference == null ? null : reference.get();
            }
            if (tile != null) {
                var raw = (android.service.quicksettings.Tile) CakeReflection.getObjectField(tile, "mTile");
                Object manager = CakeReflection.getObjectField(tile, "mServiceManager");
                int shown = CakeReflection.getIntField(chain.getArgs().get(0), "state");
                if (pendingClickAllowed(shown, raw.getState(),
                        Boolean.TRUE.equals(CakeReflection.callMethod(manager, "hasPendingBind")),
                        Boolean.TRUE.equals(CakeReflection.callMethod(tile, "isAvailable")))) {
                    // Keep the actual unavailable presentation. Only enable the original click
                    // listener (including accessibility); it still runs falsing/policy checks.
                    ((android.view.View) chain.getThisObject()).setClickable(true);
                }
            }
        } catch (Throwable ignored) { /* never invent a tile state or replace its listener */ }
        return result;
    }

    static boolean pendingClickAllowed(int shown, int actual, boolean pending, boolean available) {
        return shown == 0 && (actual == 1 || actual == 2) && pending && available;
    }

    private Object click(Chain chain) throws Throwable {
        Click next = null;
        if (ready) try {
            Object tile = chain.getThisObject();
            var state = (android.service.quicksettings.Tile) CakeReflection.getObjectField(tile, "mTile");
            if (state.getState() != android.service.quicksettings.Tile.STATE_UNAVAILABLE) {
                Object manager = CakeReflection.getObjectField(CakeReflection.getObjectField(tile, "mServiceManager"), "mStateManager");
                Click old;
                synchronized (clicks) { old = clicks.remove(manager); }
                cancel(old);
                Context context = (Context) CakeReflection.getObjectField(tile, "mUserContext");
                ComponentName component = (ComponentName) CakeReflection.getObjectField(tile, "mComponent");
                int user = CakeReflection.getIntField(tile, "mUser");
                var intent = (Intent) CakeReflection.getObjectField(manager, "mIntent");
                var ownerUser = (UserHandle) CakeReflection.getObjectField(manager, "mUser");
                if (component.equals(intent.getComponent()) && user == ownerUser.hashCode()
                        && CakeReflection.getObjectField(tile, "mService") == manager) {
                    var connection = SystemUiInteractionClient.connect(context, InteractionProtocol.TILE_CLICK);
                    if (connection != null) {
                        next = new Click(manager, component, user, context, (IBinder) CakeReflection.getObjectField(tile, "mToken"),
                                (IBinder) CakeReflection.getObjectField(manager, "mToken"), connection);
                        if (Build.VERSION.SDK_INT >= 34) {
                            next.uiHandler = CakeReflection.getObjectField(tile, "mUiHandler");
                            var pending = (PendingIntent) CakeReflection.callMethod(state, "getActivityLaunchForClick");
                            if (pending != null) next.sender = ((IInterface) CakeReflection.callMethod(pending, "getTarget")).asBinder();
                        }
                        Bundle reply = connection.api().prepare(connection.token(), next.request(InteractionProtocol.TILE_CANDIDATE));
                        if (valid(next, reply)) next.nonce = reply.getBinder(InteractionProtocol.TILE_NONCE);
                        if (next.nonce == null) next = null;
                    }
                }
            }
        } catch (Throwable ignored) { /* no evidence for this click */ }
        Click previous = buildingClick.get();
        set(buildingClick, next);
        boolean completed = false;
        try {
            Object result = chain.proceed();
            completed = true;
            if (next != null && currentClick(next.manager) == next) try {
                deferred.take(next.manager, next.component.getPackageName(), next.component.getClassName(),
                        next.user, next.connection.token(), SystemClock.elapsedRealtime());
                // A passive result expires after 5s, but a later genuine click still needs its
                // own cold bind when platform mBound describes a request, not a connection.
                // Never retry an actual bind already attempted by this click.
                boolean bind;
                synchronized (clicks) { bind = !next.bindAttempted; }
                if (bind && next.sender == null && bindFlag(next.manager, "mBound") && !bindFlag(next.manager, "mIsBound")) {
                    retry(next);
                }
            } catch (Throwable ignored) { cancel(next); }
            return result;
        }
        finally { set(buildingClick, previous); if (!completed) cancel(next); }
    }

    private Object addWindow(Chain chain) throws Throwable {
        Click click = ready ? buildingClick.get() : null;
        Object[] forwarded = null;
        if (click != null) try {
            var args = chain.getArgs();
            int type = (int) CakeReflection.getStaticObjectField(android.view.WindowManager.LayoutParams.class, "TYPE_QS_DIALOG");
            if (args.get(0) == click.dialog && (int) args.get(1) == type) {
                Bundle options = args.get(3) instanceof Bundle original ? new Bundle(original) : new Bundle();
                options.putBinder(InteractionProtocol.TILE_CANDIDATE_MARKER, click.nonce);
                if (args.get(3) == null) options.putBoolean(InteractionProtocol.TILE_NULL_OPTIONS, true);
                forwarded = args.toArray();
                forwarded[3] = options;
            }
        } catch (Throwable ignored) { /* retain original options */ }
        Object result = forwarded == null ? chain.proceed() : chain.proceed(forwarded);
        if (forwarded != null && ready) try {
            Bundle reply = click.connection.api().prepare(click.connection.token(), click.request(InteractionProtocol.TILE_CLICK));
            if (valid(click, reply)) {
                click.operation = reply.getBinder(InteractionProtocol.OPERATION);
                click.expiresAt = reply.getLong(InteractionProtocol.EXPIRES_AT);
                if (click.operation != null && click.expiresAt > SystemClock.elapsedRealtime()) {
                    Click displaced = null;
                    boolean stored;
                    synchronized (clicks) {
                        clicks.values().removeIf(item -> item.expiresAt <= SystemClock.elapsedRealtime());
                        stored = ready && (clicks.size() < 128 || clicks.containsKey(click.manager));
                        if (stored) displaced = clicks.put(click.manager, click);
                    }
                    cancel(displaced);
                    if (!stored) cancel(click);
                }
            }
        } catch (Throwable ignored) { cancel(click); }
        return result;
    }

    private void retry(Click click) {
        Runnable action = () -> {
            if (currentClick(click.manager) != click) return;
            synchronized (clicks) {
                if (click.bindAttempted) return;
                click.bindAttempted = true;
            }
            Click previous = bindingClick.get();
            set(bindingClick, click);
            try {
                if (bindFlag(click.manager, "mBound") && !bindFlag(click.manager, "mIsBound")) {
                    boolean flushOnly = bindFlag(click.manager, "mUnbindImmediate");
                    CakeReflection.callMethod(click.manager, "setBindService", new Class<?>[]{boolean.class}, true);
                    // A previous passive flush can leave mBound=true without a connection.
                    // The first platform call only cancels that flush; it does not attempt bind.
                    // Let the platform finish that transition, then make the one real attempt.
                    if (flushOnly && !bindFlag(click.manager, "mUnbindImmediate")
                            && currentClick(click.manager) == click && bindFlag(click.manager, "mBound")
                            && !bindFlag(click.manager, "mIsBound"))
                        CakeReflection.callMethod(click.manager, "setBindService", new Class<?>[]{boolean.class}, true);
                }
            }
            catch (Throwable ignored) { cancel(click); }
            finally { set(bindingClick, previous); }
        };
        if (Build.VERSION.SDK_INT <= 33) {
            if (!((Handler) CakeReflection.getObjectField(click.manager, "mHandler")).post(action)) cancel(click);
        } else ((java.util.concurrent.Executor) CakeReflection.getObjectField(click.manager, "mExecutor")).execute(action);
    }

    private static boolean bindFlag(Object manager, String field) {
        Object value = CakeReflection.getObjectField(manager, field);
        return value instanceof java.util.concurrent.atomic.AtomicBoolean flag ? flag.get() : Boolean.TRUE.equals(value);
    }

    private Object onClick(Chain chain) throws Throwable {
        var drain = drainingClick.get();
        var source = drain == null ? buildingClick.get() : drain.source();
        if (!ready || source == null || source.manager != chain.getThisObject()
                || source.dialog != chain.getArgs().get(0) || currentClick(source.manager) != source) source = null;
        Click previous = deliveringClick.get();
        set(deliveringClick, source);
        try { return chain.proceed(); }
        finally { set(deliveringClick, previous); }
    }

    private Object queueClick(Chain chain) throws Throwable {
        var source = deliveringClick.get();
        Object result = chain.proceed();
        if (source != null && source.manager == chain.getThisObject() && (int) chain.getArgs().get(0) == onClickMessage) {
            synchronized (clicks) {
                if (currentClick(source.manager) == source) source.queued = true;
            }
        }
        return result;
    }

    private Object drainClicks(Chain chain) throws Throwable {
        Click source;
        synchronized (clicks) {
            source = currentClick(chain.getThisObject());
            if (source == null || !source.queued) source = null;
            else source.queued = false;
        }
        var previous = drainingClick.get();
        set(drainingClick, new ClickDrain(source));
        try { return chain.proceed(); }
        finally { set(drainingClick, previous); }
    }

    private Object sendClick(Chain chain) throws Throwable {
        Click click = deliveringClick.get();
        boolean claimed = false;
        boolean matches = false;
        if (click != null && currentClick(click.manager) == click) try {
            Object wrapper = Build.VERSION.SDK_INT <= 34 ? CakeReflection.getObjectField(click.manager, "mWrapper")
                    : ((java.util.Optional<?>) CakeReflection.getObjectField(click.manager, "mOptionalWrapper")).orElse(null);
            matches = wrapper == chain.getThisObject() && chain.getArgs().get(0) == click.dialog;
        } catch (Throwable ignored) { /* unknown wrapper cannot consume this click */ }
        if (matches) try {
            Bundle reply = click.connection.api().prepare(click.connection.token(), click.request(InteractionProtocol.TILE_ON_CLICK));
            if (valid(click, reply)) {
                claimed = true;
                synchronized (clicks) { clicks.remove(click.manager, click); }
            }
            else cancel(click);
        } catch (Throwable ignored) { cancel(click); }
        boolean accepted = false;
        try {
            Object result = chain.proceed();
            accepted = Boolean.TRUE.equals(result);
            return result;
        } finally {
            if (claimed) try { click.connection.api().finish(click.connection.token(), click.operation, accepted ? 1 : 0); }
            catch (Throwable ignored) { /* preserve original result and expiry */ }
        }
    }

    private Click currentClick(Object manager) {
        synchronized (clicks) {
            Click click = clicks.get(manager);
            if (!ready || click == null || click.expiresAt <= SystemClock.elapsedRealtime()) {
                if (click != null) clicks.remove(manager);
                return null;
            }
            return click;
        }
    }

    private static boolean valid(Click click, Bundle reply) {
        if (reply == null || reply.getLong(InteractionProtocol.SERVER_EPOCH) != click.connection.epoch()
                || reply.getInt(InteractionProtocol.STATUS, -1) == InteractionProtocol.NOT_READY)
            SystemUiInteractionClient.invalidate(click.connection);
        return reply != null && reply.getLong(InteractionProtocol.SERVER_EPOCH) == click.connection.epoch()
                && reply.getInt(InteractionProtocol.STATUS, -1) == InteractionProtocol.READY;
    }

    private void cancel(Click click) {
        if (click == null || click.operation == null) return;
        synchronized (clicks) { clicks.remove(click.manager, click); }
        try { click.connection.api().finish(click.connection.token(), click.operation, 0); }
        catch (Throwable ignored) { /* server expiry is independent */ }
    }

    private static <T> void set(ThreadLocal<T> local, T value) { if (value == null) local.remove(); else local.set(value); }

    private Object activity(Chain chain) throws Throwable {
        Click click = buildingClick.get();
        try {
            if (click == null || click.sender == null || !(chain.getArgs().get(0) instanceof PendingIntent pi)
                    || ((IInterface) CakeReflection.callMethod(pi, "getTarget")).asBinder() != click.sender) click = null;
        } catch (Throwable ignored) { click = null; }
        Click previous = activityClick.get();
        set(activityClick, click);
        boolean completed = false;
        try {
            Object result = chain.proceed();
            completed = true;
            return result;
        } finally {
            set(activityClick, previous);
            if (!completed) cancel(click);
        }
    }

    private Object activityStarter(Chain chain) throws Throwable {
        Click click = activityClick.get();
        Object previous = activityExecutor.get();
        Object executor = null;
        if (click != null) try {
            Object owner = Build.VERSION.SDK_INT == 34 ? CakeReflection.getSurroundingThis(chain.getThisObject()) : chain.getThisObject();
            executor = CakeReflection.getObjectField(owner, "mainExecutor");
        } catch (Throwable ignored) { /* unknown implementation cannot carry the source */ }
        set(activityExecutor, executor);
        try { return chain.proceed(); }
        finally { set(activityExecutor, previous); }
    }

    private Runnable carry(Click click, Runnable original) {
        Object executor = activityExecutor.get();
        return () -> {
            Click previous = activityClick.get();
            Object previousExecutor = activityExecutor.get();
            set(activityClick, ready && currentClick(click.manager) == click ? click : null);
            set(activityExecutor, activityClick.get() == click ? executor : null);
            boolean completed = false;
            try { original.run(); completed = true; }
            finally {
                set(activityClick, previous);
                set(activityExecutor, previousExecutor);
                if (!completed) cancel(click);
            }
        };
    }

    private Object post(Chain chain, int index, boolean executor) throws Throwable {
        Object[] forwarded = null;
        Click bind = bindingClick.get();
        if (ready && executor && bind != null && chain.getThisObject() == bindingExecutor.get()) try {
            if (chain.getArgs().get(index) instanceof Runnable original) {
                forwarded = chain.getArgs().toArray();
                forwarded[index] = (Runnable) () -> {
                    Click previous = bindingClick.get();
                    set(bindingClick, ready && currentClick(bind.manager) == bind ? bind : null);
                    try { original.run(); }
                    finally { set(bindingClick, previous); }
                };
            }
        } catch (Throwable ignored) { /* binding evidence never attaches to another executor */ }
        Click click = activityClick.get();
        if (forwarded == null && ready && click != null) try {
            boolean matches = executor ? chain.getThisObject() == activityExecutor.get()
                    : chain.getThisObject() == click.uiHandler;
            if (matches && chain.getArgs().get(index) instanceof Runnable runnable) {
                forwarded = chain.getArgs().toArray();
                forwarded[index] = carry(click, runnable);
            }
        } catch (Throwable ignored) { /* no callback association */ }
        return forwarded == null ? chain.proceed() : chain.proceed(forwarded);
    }

    private Object dismiss(Chain chain) throws Throwable {
        Object[] forwarded = null;
        Click click = activityClick.get();
        if (ready && click != null && chain.getArgs().get(0) instanceof Runnable runnable) {
            forwarded = chain.getArgs().toArray();
            forwarded[0] = carry(click, runnable);
        }
        return forwarded == null ? chain.proceed() : chain.proceed(forwarded);
    }

    private Object animator(Chain chain, Class<?> starter, int index) throws Throwable {
        Object[] forwarded = null;
        Click click = activityClick.get();
        if (ready && click != null) try {
            Object original = chain.getArgs().get(index);
            Object wrapped = Proxy.newProxyInstance(starter.getClassLoader(), new Class<?>[]{starter}, (proxy, method, values) -> {
                Click previous = activityClick.get();
                set(activityClick, ready && currentClick(click.manager) == click ? click : null);
                try { return method.invoke(original, values); }
                catch (InvocationTargetException error) { throw error.getCause(); }
                finally { set(activityClick, previous); }
            });
            forwarded = chain.getArgs().toArray();
            forwarded[index] = wrapped;
        } catch (Throwable ignored) { /* original animation callback remains intact */ }
        return forwarded == null ? chain.proceed() : chain.proceed(forwarded);
    }

    private Object sendActivity(Chain chain) throws Throwable {
        Click click = ready ? activityClick.get() : null;
        Object[] forwarded = null;
        IBinder operation = null;
        if (click != null) try {
            var args = chain.getArgs();
            if (args.get(1) instanceof IInterface sender && sender.asBinder() == click.sender
                    && currentClick(click.manager) == click) {
                Bundle options = (Bundle) args.get(8);
                Bundle request = click.request(InteractionProtocol.TILE_ACTIVITY);
                request.putParcelable(InteractionProtocol.FILL_IN, nep.timeline.cirno.binder.NotificationIntents.routingCopy((Intent) args.get(4)));
                request.putString(InteractionProtocol.RESOLVED_TYPE, (String) args.get(5));
                request.putInt(InteractionProtocol.LAUNCH_FLAGS, InteractionProtocol.launchFlags(options));
                Bundle reply = click.connection.api().prepare(click.connection.token(), request);
                if (valid(click, reply)) {
                    operation = reply.getBinder(InteractionProtocol.OPERATION);
                    if (operation != null) {
                        Bundle copy = options == null ? new Bundle() : new Bundle(options);
                        copy.putBinder(InteractionProtocol.SEND_MARKER, operation);
                        if (options == null) copy.putBoolean(InteractionProtocol.NULL_SEND_OPTIONS, true);
                        forwarded = args.toArray();
                        forwarded[8] = copy;
                        synchronized (clicks) { clicks.remove(click.manager, click); }
                    }
                }
            }
        } catch (Throwable ignored) { /* preserve the platform send */ }
        try { return forwarded == null ? chain.proceed() : chain.proceed(forwarded); }
        finally {
            if (operation != null) try { click.connection.api().finish(click.connection.token(), operation, 0); }
            catch (Throwable ignored) { /* expiry remains server-owned */ }
            else if (click != null) cancel(click);
        }
    }

    private Object bind(Chain chain) throws Throwable {
        if (!ready || !isActive()) return chain.proceed();
        if (Build.VERSION.SDK_INT <= 33) {
            Object manager = chain.getThisObject();
            boolean requested = Boolean.TRUE.equals(chain.getArgs().get(0));
            cancelDispatch(manager);
            if (requested && dispatchLegacyBind(manager)) return null;
        }
        TileBindContext.Binding next = null;
        try {
            Object manager = chain.getThisObject();
            var intent = (Intent) CakeReflection.getObjectField(manager, "mIntent");
            var user = (UserHandle) CakeReflection.getObjectField(manager, "mUser");
            if (chain.getArgs().size() > 0 && Boolean.FALSE.equals(chain.getArgs().get(0))) deferred.remove(manager);
            if (intent != null && intent.getComponent() != null && user != null
                    && !(chain.getArgs().size() > 0 && Boolean.FALSE.equals(chain.getArgs().get(0))))
                next = new TileBindContext.Binding(manager, intent.getComponent(), user.hashCode(), bindSource(manager));
        } catch (Throwable ignored) { /* nested unknown calls get an empty scope */ }
        var previous = TileBindContext.replace(next);
        try {
            return chain.proceed();
        } finally {
            TileBindContext.replace(previous);
        }
    }

    private boolean dispatchLegacyBind(Object manager) {
        Object queued = null;
        try {
            var intent = (Intent) CakeReflection.getObjectField(manager, "mIntent");
            Object owner = intent.getExtras().getBinder(platformServiceKey);
            Object services = tileServicesClass.isInstance(owner) ? CakeReflection.getObjectField(owner, "mServices") : null;
            if (services != null && Thread.holdsLock(services)) {
                Object ticket = bindDispatch.enqueue(manager);
                queued = ticket;
                long deadline = SystemClock.elapsedRealtime() + TileDeferredBindings.TTL_MS;
                Handler handler = (Handler) CakeReflection.getObjectField(manager, "mHandler");
                boolean posted = ticket != null && handler.postAtTime(() -> {
                    if (!ready) return;
                    try {
                        boolean registered = false;
                        synchronized (services) {
                            for (Object value : ((java.util.Map<?, ?>) services).values()) {
                                if (CakeReflection.getObjectField(value, "mStateManager") == manager) {
                                    registered = true;
                                    break;
                                }
                            }
                        }
                        if (bindDispatch.take(manager, ticket) && registered && ready && SystemClock.elapsedRealtime() < deadline) {
                            // Fresh platform invocation after releasing the services monitor;
                            // never retain a Chain, a Binder caller, or a user click scope.
                            CakeReflection.callMethod(manager, "setBindService", new Class<?>[]{boolean.class}, true);
                        }
                    } catch (Throwable ignored) { /* platform callback/expiry owns failure */ }
                    finally { bindDispatch.take(manager, ticket); }
                }, ticket, SystemClock.uptimeMillis());
                if (posted) {
                    if (!ready) cancelDispatch(manager);
                    return true;
                }
                bindDispatch.take(manager, ticket);
            }
        } catch (Throwable ignored) {
            bindDispatch.take(manager, queued);
            // An unsupported branch retains platform behavior.
        }
        return false;
    }

    private void cancelDispatch(Object manager) {
        Object ticket = bindDispatch.remove(manager);
        if (ticket != null) try {
            ((Handler) CakeReflection.getObjectField(manager, "mHandler")).removeCallbacksAndMessages(ticket);
        } catch (Throwable ignored) { /* queued task still rejects a stale ticket */ }
    }

    private Click bindSource(Object manager) {
        Click source = bindingClick.get();
        if (source == null && Build.VERSION.SDK_INT <= 33) source = buildingClick.get();
        return source != null && source.manager == manager && currentClick(manager) == source ? source : null;
    }

    private Object scheduleBind(Chain chain) throws Throwable {
        Click click = ready && Boolean.TRUE.equals(chain.getArgs().get(0)) ? buildingClick.get() : null;
        Object executor = null;
        try {
            if (click != null && click.manager == chain.getThisObject() && currentClick(click.manager) == click)
                executor = CakeReflection.getObjectField(click.manager, "mExecutor");
            else click = null;
        } catch (Throwable ignored) { click = null; }
        Click previous = bindingClick.get();
        Object previousExecutor = bindingExecutor.get();
        set(bindingClick, click);
        set(bindingExecutor, executor);
        try { return chain.proceed(); }
        finally { set(bindingClick, previous); set(bindingExecutor, previousExecutor); }
    }

    private Object contextBind(Chain chain) throws Throwable {
        var binding = ready ? TileBindContext.current() : null;
        if (binding == null) return chain.proceed();
        if (binding.operation() instanceof Click click) synchronized (clicks) { click.bindAttempted = true; }
        Object[] forwarded = null;
        IBinder attempt = null;
        long expiresAt = 0;
        SystemUiInteractionClient.Connection connection = null;
        try {
            var args = chain.getArgs();
            Intent source = (Intent) args.get(0);
            if (args.get(1) == binding.manager() && source != null && binding.component().equals(source.getComponent())
                    && args.get(3) instanceof UserHandle user && user.hashCode() == binding.user()
                    && canPrepareBind(source.getExtras())) {
                connection = SystemUiInteractionClient.connect((android.content.Context) chain.getThisObject(),
                        InteractionProtocol.TILE_BIND_ATTEMPT);
                if (connection != null) {
                    var managerToken = (IBinder) CakeReflection.getObjectField(binding.manager(), "mToken");
                    Bundle currentExtras = source.getExtras();
                    if (managerToken == null || currentExtras == null
                            || currentExtras.getBinder(InteractionProtocol.PLATFORM_TILE_TOKEN) != managerToken)
                        throw new IllegalStateException("Tile bind manager mismatch");
                    Bundle request = new Bundle();
                    request.putInt(InteractionProtocol.SOURCE, InteractionProtocol.TILE_BIND_ATTEMPT);
                    request.putParcelable(InteractionProtocol.TILE_COMPONENT, binding.component());
                    request.putInt(InteractionProtocol.USER_ID, binding.user());
                    request.putBinder(InteractionProtocol.TILE_MANAGER, managerToken);
                    Bundle reply = connection.api().prepare(connection.token(), request);
                    if (reply == null || reply.getLong(InteractionProtocol.SERVER_EPOCH) != connection.epoch()
                            || reply.getInt(InteractionProtocol.STATUS, -1) == InteractionProtocol.NOT_READY)
                        SystemUiInteractionClient.invalidate(connection);
                    else if (reply.getInt(InteractionProtocol.STATUS, -1) == InteractionProtocol.READY) {
                        attempt = reply.getBinder(InteractionProtocol.TILE_ATTEMPT);
                        expiresAt = reply.getLong(InteractionProtocol.EXPIRES_AT);
                    }
                    Click click = binding.operation() instanceof Click actual && currentClick(binding.manager()) == actual ? actual : null;
                    if (click != null && click.connection.token() != connection.token()) {
                        cancel(click);
                        click = null;
                    }
                    if (ready && (attempt != null || click != null)) {
                        Intent copy = new Intent(source);
                        Bundle extras = source.getExtras() == null ? new Bundle() : new Bundle(source.getExtras());
                        if (attempt != null) extras.putBinder(InteractionProtocol.TILE_ATTEMPT_MARKER, attempt);
                        if (click != null) extras.putBinder(InteractionProtocol.TILE_OPERATION_MARKER, click.operation);
                        copy.replaceExtras(extras);
                        forwarded = args.toArray();
                        forwarded[0] = copy;
                    }
                }
            }
        } catch (Throwable ignored) { /* no module failure may replace the platform bind */ }
        boolean completed = false;
        boolean accepted = false;
        try {
            Object result = forwarded == null ? chain.proceed() : chain.proceed(forwarded);
            accepted = Boolean.TRUE.equals(result);
            completed = true;
            return result;
        }
        finally {
            if (attempt != null && connection != null) try {
                Bundle reply = connection.api().getAttemptResult(connection.token(), attempt);
                int result = reply != null && reply.getLong(InteractionProtocol.SERVER_EPOCH) == connection.epoch()
                        && reply.getInt(InteractionProtocol.STATUS, -1) == InteractionProtocol.READY
                        ? reply.getInt(InteractionProtocol.ATTEMPT_RESULT, InteractionProtocol.ATTEMPT_UNKNOWN)
                        : InteractionProtocol.ATTEMPT_UNKNOWN;
                if (ready && completed && !accepted)
                    deferred.record(binding.manager(), binding.component().getPackageName(), binding.component().getClassName(),
                            binding.user(), connection.token(), result, SystemClock.elapsedRealtime(), expiresAt);
                else deferred.remove(binding.manager());
            } catch (Throwable ignored) {
                deferred.remove(binding.manager());
                SystemUiInteractionClient.invalidate(connection);
            }
        }
    }

    private boolean canPrepareBind(Bundle extras) {
        Object owner = extras == null ? null : extras.getBinder(platformServiceKey);
        // The legacy setBindService wrapper moves known held-monitor invocations to its Handler.
        // Keep this last guard for unsupported callers or a failed Handler post.
        return tileServicesClass.isInstance(owner) && !Thread.holdsLock(CakeReflection.getObjectField(owner, "mServices"));
    }

    private static HookTarget hook(Method method, CakeHooker.ReplacementCallback callback) {
        return HookTarget.resolve(method.getName(), ignored -> List.of(method), ignored -> callback);
    }

    private static void requireField(Class<?> owner, String name, Class<?> type) {
        if (CakeReflection.findField(owner, name).getType() != type)
            throw new IllegalStateException("Unexpected tile field: " + name);
    }

    private static Method checked(Class<?> owner, String name, Class<?> returns, Object... args) {
        Method method = CakeReflection.findMethodExact(owner, name, args);
        if (method.getReturnType() != returns || !XposedInstance.deoptimize(method))
            throw new IllegalStateException("Tile transport contract: " + method);
        return method;
    }
}
