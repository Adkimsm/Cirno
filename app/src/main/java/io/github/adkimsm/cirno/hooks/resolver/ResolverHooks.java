package io.github.adkimsm.cirno.hooks.resolver;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import android.os.Binder;
import android.os.Build;
import android.os.Bundle;
import android.os.IBinder;
import android.os.SystemClock;
import android.os.UserHandle;
import android.view.View;

import java.lang.ref.WeakReference;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.WeakHashMap;

import io.github.libxposed.api.XposedInterface.Chain;
import io.github.adkimsm.cirno.binder.IHookInteractionService;
import io.github.adkimsm.cirno.binder.InteractionProtocol;
import io.github.adkimsm.cirno.binder.NotificationIntents;
import io.github.adkimsm.cirno.framework.HookTarget;
import io.github.adkimsm.cirno.framework.MethodHook;
import io.github.adkimsm.cirno.framework.XposedInstance;
import io.github.adkimsm.cirno.hooks.android.activity.ShareActivityDispatchHook;
import io.github.adkimsm.cirno.reflect.CakeHooker;
import io.github.adkimsm.cirno.reflect.CakeReflection;

/** Binds a user choice to the final launch; automatic selection has no selection scope. */
public final class ResolverHooks extends MethodHook {
    private static final Uri PROVIDER = Uri.parse("content://io.github.adkimsm.cirno.binder");
    private static final long SELECTION_TTL = 120_000;
    private final boolean legacy;
    private final boolean forwarder;
    private final IBinder deathToken = new Binder();
    private final long clientEpoch = SystemClock.elapsedRealtimeNanos();
    private final ThreadLocal<Activity> selecting = new ThreadLocal<>();
    private final ThreadLocal<Selection> chosen = new ThreadLocal<>();
    private final ThreadLocal<Selection> dispatching = new ThreadLocal<>();
    private final WeakHashMap<Activity, Selection> awaiting = new WeakHashMap<>();
    private final WeakHashMap<View, MiniChoice> miniChoices = new WeakHashMap<>();
    private volatile Client client;
    private volatile boolean ready;
    private int required;

    public ResolverHooks(ClassLoader loader, boolean legacy) {
        this(loader, legacy, false);
    }

    public ResolverHooks(ClassLoader loader, boolean legacy, boolean forwarder) {
        super(loader);
        this.legacy = legacy;
        this.forwarder = forwarder;
    }

    @Override protected HookTarget[] getTargets() {
        int sdk = Build.VERSION.SDK_INT;
        if (sdk < 31 || (!legacy && sdk <= 32)) return new HookTarget[0];
        if (forwarder) return forwarderTargets(sdk);
        String base = legacy ? "com.android.internal.app." : "com.android.intentresolver.";
        var chooser = CakeReflection.findClass(base + "ChooserActivity", classLoader);
        var target = CakeReflection.findClass(base + "chooser.TargetInfo", classLoader);
        var select = method(chooser, "startSelected", void.class, int.class, boolean.class, boolean.class);
        var selected = method(chooser, "onTargetSelected", boolean.class, legacy ? new Object[]{target, boolean.class}
                : new Object[]{target});
        var launch = method(legacy ? CakeReflection.findClass(base + "ResolverActivity", classLoader) : chooser,
                "safelyStartActivityInternal", void.class, legacy && sdk <= 33 ? new Object[]{target, UserHandle.class}
                        : new Object[]{target, UserHandle.class, Bundle.class});
        var destroy = method(chooser, "onDestroy", void.class);
        var proxy = CakeReflection.findClass("android.app.IActivityTaskManager$Stub$Proxy", classLoader);
        var send = method(proxy, "startActivityAsCaller", int.class, ShareActivityDispatchHook.senderArgs(sdk));
        var userSend = method(proxy, "startActivityAsUser", int.class, ShareActivityDispatchHook.userSenderArgs());
        method(Activity.class, "getActivityToken", IBinder.class);
        var hooks = new ArrayList<>(List.of(hook(select, this::select), hook(selected, this::selected),
                hook(launch, this::launch), hook(send, chain -> send(chain, false)),
                hook(userSend, chain -> send(chain, true)), hook(destroy, this::destroy)));
        var resolver = CakeReflection.findClass(base + "ResolverActivity", classLoader);
        hooks.add(hook(method(resolver, "startSelected", void.class, int.class, boolean.class, boolean.class), this::select));
        hooks.add(hook(method(resolver, "onTargetSelected", boolean.class, target, boolean.class), this::selected));
        if (!legacy) hooks.add(hook(method(resolver, "safelyStartActivityInternal", void.class,
                target, UserHandle.class, Bundle.class), this::launch));
        hooks.add(hook(method(resolver, "onDestroy", void.class), this::destroy));
        if (!legacy || sdk >= 33) {
            hooks.add(hook(method(resolver, "configureMiniResolverContent", void.class, legacy ? new Object[]{}
                    : new Object[]{"com.android.intentresolver.icons.TargetDataLoader"}), this::miniResolver));
            hooks.add(hook(method(View.class, "performClick", boolean.class), this::miniClick));
        }
        if (legacy) {
            var result = method(chooser, "onRefinementResult", void.class, target, Intent.class);
            hooks.add(hook(result, this::legacyRefinement));
            hooks.add(hook(method(chooser, "onRefinementCanceled", void.class), this::destroy));
        } else {
            Class<?> manager = CakeReflection.findClass(base + "ChooserRefinementManager", classLoader);
            Class<?> completion = CakeReflection.findClass(manager.getName() + "$RefinementCompletion", classLoader);
            Class<?> receiver = CakeReflection.findClass(manager.getName() + "$RefinementResultReceiver", classLoader);
            hooks.add(hook(method(receiver, "onReceiveResult", void.class, int.class, Bundle.class), this::refinementResult));
            hooks.add(hook(method(completion, "consume", boolean.class), this::consume));
        }
        required = hooks.size();
        return hooks.toArray(new HookTarget[0]);
    }

    private HookTarget[] forwarderTargets(int sdk) {
        if (sdk < 34) return new HookTarget[0]; // Earlier AOSP forwarders have no consent UI.
        var owner = CakeReflection.findClass("com.android.internal.app.IntentForwarderActivity", classLoader);
        var proxy = CakeReflection.findClass("android.app.IActivityTaskManager$Stub$Proxy", classLoader);
        var build = sdk == 34
                ? method(owner, "maybeShowUserConsentMiniResolver", void.class, ResolveInfo.class, Intent.class, "android.content.pm.UserInfo")
                : method(owner, "buildMiniResolver", void.class, ResolveInfo.class, Intent.class, int.class, String.class,
                        android.content.pm.PackageManager.class);
        required = 4;
        return new HookTarget[]{hook(build, chain -> forwarderBuilt(chain, sdk)),
                hook(method(View.class, "performClick", boolean.class), this::miniClick),
                hook(method(proxy, "startActivityAsCaller", int.class, ShareActivityDispatchHook.senderArgs(sdk)),
                        chain -> send(chain, false)),
                hook(method(owner, "onDestroy", void.class), this::destroy)};
    }

    private Object forwarderBuilt(Chain chain, int sdk) throws Throwable {
        Object result = chain.proceed();
        if (ready) try {
            var info = (ResolveInfo) chain.getArgs().get(0);
            var intent = (Intent) chain.getArgs().get(1);
            int user = sdk == 34 ? CakeReflection.getIntField(chain.getArgs().get(2), "id") : (int) chain.getArgs().get(2);
            if (info != null && info.activityInfo != null && info.activityInfo.applicationInfo != null
                    && user == UserHandle.getUserHandleForUid(info.activityInfo.applicationInfo.uid).hashCode())
                rememberMini((Activity) chain.getThisObject(), "button_open", new ForwardChoice(info, NotificationIntents.routingCopy(intent), user));
        } catch (Throwable ignored) { /* no exact cross-profile confirmation */ }
        return result;
    }

    @Override protected void onHooked() {
        if (getInstalledHandleCount() == required) ready = true;
        else unhook();
    }

    @Override protected void onUnhooked() {
        ready = false;
        client = null;
        synchronized (awaiting) { awaiting.clear(); }
        synchronized (miniChoices) { miniChoices.clear(); }
    }

    private Object select(Chain chain) throws Throwable {
        if (!ready) return chain.proceed();
        Activity owner = (Activity) chain.getThisObject();
        synchronized (awaiting) { awaiting.remove(owner); }
        Activity previous = selecting.get();
        set(selecting, owner);
        try { return chain.proceed(); }
        finally { set(selecting, previous); }
    }

    private Object selected(Chain chain) throws Throwable {
        Activity owner = selecting.get();
        Selection active = chosen.get();
        if (active != null && active.owner.get() == chain.getThisObject()
                && (owner == null || active.target == chain.getArgs().get(0))) return chain.proceed();
        Selection next = null;
        if (ready && owner == chain.getThisObject()) try {
            Object target = chain.getArgs().get(0);
            var info = (ResolveInfo) CakeReflection.callMethod(target, "getResolveInfo");
            ComponentName component = targetComponent(target);
            if (info != null && info.activityInfo != null && component != null)
                next = new Selection(new WeakReference<>(owner), target, component, info.activityInfo.applicationInfo.uid,
                        SystemClock.elapsedRealtime() + SELECTION_TTL);
        } catch (Throwable ignored) { /* no verified selection */ }
        var previous = chosen.get();
        set(chosen, next);
        Object result;
        try { result = chain.proceed(); }
        finally { set(chosen, previous); }
        if (next != null && ready && !next.used && Boolean.FALSE.equals(result)) try {
            Object receiver = receiver(owner);
            if (receiver != null) {
                next.receiver = new WeakReference<>(receiver);
                synchronized (awaiting) {
                    long now = SystemClock.elapsedRealtime();
                    awaiting.values().removeIf(item -> now >= item.expiresAt || item.receiver == null || item.receiver.get() == null);
                    if (ready) awaiting.put(owner, next);
                }
            }
        } catch (Throwable ignored) { /* unassociated async branch */ }
        return result;
    }

    private Object receiver(Activity owner) {
        Object manager = legacy ? owner : CakeReflection.getObjectField(owner, "mRefinementManager");
        return CakeReflection.getObjectField(manager, "mRefinementResultReceiver");
    }

    private Object legacyRefinement(Chain chain) throws Throwable {
        Activity owner = (Activity) chain.getThisObject();
        Selection next;
        synchronized (awaiting) { next = awaiting.remove(owner); }
        try {
            if (next != null && next.receiver.get() != null && next.receiver.get() == receiver(owner)
                    && next.target == chain.getArgs().get(0)) next.refined = true;
            else next = null;
        } catch (Throwable ignored) { next = null; }
        var previous = chosen.get();
        set(chosen, next);
        try { return chain.proceed(); }
        finally { set(chosen, previous); }
    }

    private Object refinementResult(Chain chain) throws Throwable {
        Selection next = null;
        synchronized (awaiting) {
            for (Selection item : awaiting.values()) {
                if (item.receiver.get() == chain.getThisObject()) {
                    next = item;
                    break;
                }
            }
        }
        var previous = chosen.get();
        set(chosen, next);
        try { return chain.proceed(); }
        finally { set(chosen, previous); }
    }

    private Object consume(Chain chain) throws Throwable {
        Object result = chain.proceed();
        var current = chosen.get();
        if (current == null && ready && Boolean.TRUE.equals(result)) try {
            // LiveData can retain a completed refinement across a lifecycle transition.
            // Match its original target identity instead of relying on the receiver's thread.
            Object original = CakeReflection.callMethod(chain.getThisObject(), "getOriginalTargetInfo");
            synchronized (awaiting) {
                for (var entry : awaiting.entrySet()) {
                    var selection = entry.getValue();
                    if (selection.target == original && !selection.used && SystemClock.elapsedRealtime() < selection.expiresAt
                            && selection.owner.get() == entry.getKey()) { current = selection; break; }
                }
            }
        } catch (Throwable ignored) { /* no matching retained refinement */ }
        if (current != null && current.receiver != null && Boolean.TRUE.equals(result)) try {
            Object completion = chain.getThisObject();
            current.refined = current.target == CakeReflection.callMethod(completion, "getOriginalTargetInfo")
                    && CakeReflection.callMethod(completion, "getRefinedIntent") instanceof Intent;
            if (current.refined) current.completion = true;
        } catch (Throwable ignored) { current.refined = false; }
        return result;
    }

    private Object destroy(Chain chain) throws Throwable {
        synchronized (awaiting) { awaiting.remove(chain.getThisObject()); }
        synchronized (miniChoices) { miniChoices.values().removeIf(item -> item.owner().get() == chain.getThisObject()); }
        var current = chosen.get();
        if (current != null && current.owner.get() == chain.getThisObject()) current.used = true;
        return chain.proceed();
    }

    private Object miniResolver(Chain chain) throws Throwable {
        Object result = chain.proceed();
        if (!ready) return result;
        try {
            Activity owner = (Activity) chain.getThisObject();
            Object pager = CakeReflection.getObjectField(owner, "mMultiProfilePagerAdapter");
            Object active = CakeReflection.callMethod(pager, "getActiveListAdapter");
            Object inactive = legacy ? CakeReflection.callMethod(pager, "getInactiveListAdapter")
                    : CakeReflection.callMethod(pager, (int) CakeReflection.callMethod(pager, "getActiveProfile") == 0
                            ? "getWorkListAdapter" : "getPersonalListAdapter");
            Object same = legacy ? ((List<?>) CakeReflection.getObjectField(active, "mDisplayList")).get(0)
                    : CakeReflection.callMethod(active, "getFirstDisplayResolveInfo");
            Object other = legacy ? ((List<?>) CakeReflection.getObjectField(inactive, "mDisplayList")).get(0)
                    : CakeReflection.callMethod(inactive, "getFirstDisplayResolveInfo");
            rememberMini(owner, "use_same_profile_browser", same);
            rememberMini(owner, "button_open", other);
        } catch (Throwable ignored) { /* no user-choice evidence for an unknown mini-resolver */ }
        return result;
    }

    private void rememberMini(Activity owner, String id, Object target) {
        int resource = owner.getResources().getIdentifier(id, "id", "android");
        View view = resource == 0 ? null : owner.findViewById(resource);
        if (view == null || target == null) return;
        synchronized (miniChoices) {
            miniChoices.values().removeIf(item -> item.owner().get() == null);
            if (miniChoices.size() < 128)
                miniChoices.put(view, new MiniChoice(new WeakReference<>(owner), target, SystemClock.elapsedRealtime() + SELECTION_TTL));
        }
    }

    private Object miniClick(Chain chain) throws Throwable {
        MiniChoice choice;
        synchronized (miniChoices) { choice = miniChoices.remove(chain.getThisObject()); }
        Selection next = null;
        if (ready && choice != null && SystemClock.elapsedRealtime() < choice.expiresAt()) try {
            Activity owner = choice.owner().get();
            var view = (View) chain.getThisObject();
            var forward = choice.target() instanceof ForwardChoice item ? item : null;
            var info = forward == null ? (ResolveInfo) CakeReflection.callMethod(choice.target(), "getResolveInfo") : forward.info();
            var component = forward == null ? targetComponent(choice.target())
                    : new ComponentName(info.activityInfo.packageName, info.activityInfo.name);
            if (owner != null && !owner.isFinishing() && !owner.isDestroyed() && view.isAttachedToWindow()
                    && view.isShown() && view.isEnabled() && info != null && info.activityInfo != null && component != null)
                next = new Selection(new WeakReference<>(owner), choice.target(), component,
                        info.activityInfo.applicationInfo.uid, SystemClock.elapsedRealtime() + SELECTION_TTL);
            if (next != null && forward != null) next.user = forward.user();
        } catch (Throwable ignored) { /* changed choice */ }
        Selection previous = chosen.get();
        Selection priorDispatch = dispatching.get();
        set(chosen, next);
        if (forwarder) set(dispatching, next);
        try { return chain.proceed(); }
        finally {
            set(chosen, previous);
            if (forwarder) set(dispatching, priorDispatch);
        }
    }

    private Object launch(Chain chain) throws Throwable {
        Selection current = chosen.get(), next = null;
        if (current == null && ready) synchronized (awaiting) {
            var retained = awaiting.get(chain.getThisObject());
            if (retained != null && retained.completion) current = retained;
        }
        if (ready && current != null && !current.used && current.owner.get() == chain.getThisObject()
                && SystemClock.elapsedRealtime() < current.expiresAt) try {
            Object target = chain.getArgs().get(0);
            int user = ((UserHandle) chain.getArgs().get(1)).hashCode();
            var info = (ResolveInfo) CakeReflection.callMethod(target, "getResolveInfo");
            if ((current.receiver == null ? current.target == target : current.refined)
                    && current.component.equals(targetComponent(target)) && info != null
                    && info.activityInfo.applicationInfo.uid == current.uid
                    && user == UserHandle.getUserHandleForUid(current.uid).hashCode()) {
                current.user = user;
                next = current;
                synchronized (awaiting) { awaiting.remove(chain.getThisObject()); }
            }
        } catch (Throwable ignored) { /* changed target */ }
        var previous = dispatching.get();
        set(dispatching, next);
        try { return chain.proceed(); }
        finally { set(dispatching, previous); }
    }

    private ComponentName targetComponent(Object target) {
        if (!legacy || target.getClass().getName().equals("com.android.internal.app.chooser.SelectableTargetInfo")) {
            var component = (ComponentName) CakeReflection.callMethod(target, "getChooserTargetComponentName");
            if (component != null) return component;
        }
        return (ComponentName) CakeReflection.callMethod(target, "getResolvedComponentName");
    }

    private Object send(Chain chain, boolean asUser) throws Throwable {
        Selection current = dispatching.get();
        if (!ready || current == null || current.used) return chain.proceed();
        Client connection = null;
        IBinder operation = null;
        Object[] forwarded = null;
        try {
            var args = chain.getArgs();
            var activity = current.owner.get();
            var activityToken = activity == null ? null : (IBinder) CakeReflection.callMethod(activity, "getActivityToken");
            var token = asUser ? activityToken : (IBinder) args.get(4);
            var intent = (Intent) args.get(asUser ? 3 : 2);
            int optionsIndex = asUser ? 10 : 9;
            ComponentName component = intent == null ? null : intent.getComponent();
            boolean forward = current.target instanceof ForwardChoice choice
                    && NotificationIntents.sameResolvedFilter(choice.intent(), intent);
            if (activity != null && !activity.isFinishing() && !activity.isDestroyed()
                    && token == activityToken
                    && (current.component.equals(component) || forward && component == null) && intent.getSelector() == null
                    && (int) args.get(args.size() - 1) == current.user) {
                current.used = true;
                connection = connect(activity);
                if (connection != null) {
                    Bundle request = new Bundle();
                    request.putInt(InteractionProtocol.SOURCE, InteractionProtocol.SHARE_SELECTION);
                    request.putBinder(InteractionProtocol.SOURCE_ACTIVITY, token);
                    request.putInt(InteractionProtocol.USER_ID, current.user);
                    request.putBoolean(InteractionProtocol.SHARE_AS_USER, asUser);
                    Intent routing = NotificationIntents.routingCopy(intent);
                    request.putParcelable(InteractionProtocol.FILL_IN, routing);
                    request.putString(InteractionProtocol.RESOLVED_TYPE, (String) args.get(asUser ? 4 : 3));
                    Bundle response = connection.api().prepare(connection.session(), request);
                    if (response == null || response.getLong(InteractionProtocol.SERVER_EPOCH) != connection.serverEpoch()
                            || response.getInt(InteractionProtocol.STATUS, -1) == InteractionProtocol.NOT_READY) client = null;
                    else if (response.getInt(InteractionProtocol.STATUS, -1) == InteractionProtocol.READY) {
                        operation = response.getBinder(InteractionProtocol.OPERATION);
                        if (!current.component.getPackageName().equals(response.getString(InteractionProtocol.TARGET_PACKAGE))
                                || !current.component.getClassName().equals(response.getString(InteractionProtocol.TARGET_CLASS))) {
                            if (operation != null) connection.api().finish(connection.session(), operation, 0);
                            operation = null;
                        }
                    }
                    if (ready && operation != null) {
                        Bundle options = args.get(optionsIndex) instanceof Bundle original ? new Bundle(original) : new Bundle();
                        if (args.get(optionsIndex) == null) options.putBoolean(InteractionProtocol.NULL_SEND_OPTIONS, true);
                        options.putBinder(InteractionProtocol.SEND_MARKER, operation);
                        if (asUser) options.putBinder(InteractionProtocol.SOURCE_MARKER, token);
                        forwarded = args.toArray();
                        forwarded[optionsIndex] = options;
                    }
                }
            }
        } catch (Throwable ignored) { client = null; }
        try { return forwarded == null ? chain.proceed() : chain.proceed(forwarded); }
        finally {
            if (operation != null && connection != null) try { connection.api().finish(connection.session(), operation, 0); }
            catch (Throwable ignored) { /* endpoint expires the operation independently */ }
        }
    }

    private Client connect(Activity owner) throws android.os.RemoteException {
        Client current = client;
        if (current != null && current.api().asBinder().isBinderAlive()) return current;
        Bundle lookup = owner.getContentResolver().call(PROVIDER, InteractionProtocol.GET_METHOD, null, null);
        if (!ready || lookup == null) return null;
        IHookInteractionService api = IHookInteractionService.Stub.asInterface(lookup.getBinder(InteractionProtocol.BINDER_KEY));
        if (api == null) return null;
        Bundle hello = api.handshake(InteractionProtocol.VERSION, clientEpoch, deathToken);
        if (!ready || hello == null || hello.getInt(InteractionProtocol.STATUS, -1) != InteractionProtocol.READY
                || hello.getInt(InteractionProtocol.PROTOCOL_VERSION, -1) != InteractionProtocol.VERSION
                || (hello.getInt(InteractionProtocol.CAPABILITIES) & InteractionProtocol.SHARE_SELECTION) == 0) return null;
        IBinder session = hello.getBinder(InteractionProtocol.SESSION);
        if (session == null) return null;
        return client = new Client(api, session, hello.getLong(InteractionProtocol.SERVER_EPOCH));
    }

    private static Method method(Class<?> owner, String name, Class<?> returns, Object... args) {
        var method = CakeReflection.findMethodExact(owner, name, args);
        if (method.getReturnType() != returns || !XposedInstance.deoptimize(method))
            throw new IllegalStateException("Resolver contract: " + method);
        return method;
    }

    private static HookTarget hook(Method method, CakeHooker.ReplacementCallback callback) {
        return HookTarget.resolve(method.getName(), ignored -> List.of(method), ignored -> callback);
    }

    private static <T> void set(ThreadLocal<T> local, T value) {
        if (value == null) local.remove();
        else local.set(value);
    }

    private record Client(IHookInteractionService api, IBinder session, long serverEpoch) {}
    private record MiniChoice(WeakReference<Activity> owner, Object target, long expiresAt) {}
    private record ForwardChoice(ResolveInfo info, Intent intent, int user) {}

    private static final class Selection {
        final WeakReference<Activity> owner;
        final Object target;
        final ComponentName component;
        final int uid;
        final long expiresAt;
        WeakReference<Object> receiver;
        int user;
        boolean refined, completion, used;

        Selection(WeakReference<Activity> owner, Object target, ComponentName component, int uid, long expiresAt) {
            this.owner = owner;
            this.target = target;
            this.component = component;
            this.uid = uid;
            this.expiresAt = expiresAt;
        }
    }
}
