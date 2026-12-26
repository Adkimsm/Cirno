package io.github.adkimsm.cirno.hooks.android.activity;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.pm.ServiceInfo;
import android.os.Binder;
import android.os.Build;
import android.os.Handler;
import android.os.IInterface;
import android.os.Process;
import android.os.UserHandle;

import java.lang.ref.WeakReference;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.Executor;

import io.github.libxposed.api.XposedInterface.Chain;
import io.github.adkimsm.cirno.framework.HookTarget;
import io.github.adkimsm.cirno.reflect.CakeReflection;

/** Only a real binding from one of the identified platform flows can carry this evidence. */
public final class NecessaryServiceBindingHook extends ComponentGateHook {
    private static final String IME = "com.android.server.inputmethod.";
    private static final String ACCESSIBILITY = "com.android.server.accessibility.AccessibilityServiceConnection";
    private static final String MANAGED = "com.android.server.notification.ManagedServices";
    private static final String WALLPAPER = "com.android.server.wallpaper.WallpaperManagerService";
    private static final String CONNECTION = "android.app.IServiceConnection";
    private static final String BIND_LISTENER = "android.permission.BIND_NOTIFICATION_LISTENER_SERVICE";
    private static final String BIND_ASSISTANT = "android.permission.BIND_NOTIFICATION_ASSISTANT_SERVICE";
    private static final ThreadLocal<Binding> ORIGIN = new ThreadLocal<>();
    private static final ThreadLocal<Transport> TRANSPORT = new ThreadLocal<>();
    private Method contextBind, dispatcher;
    private Class<?> wallpaperConnection;
    private Class<?> imeMainConnection, imeVisibleConnection, imeBackgroundConnection;
    private int required;
    private boolean inlinedAccessibility;

    public NecessaryServiceBindingHook(ClassLoader loader) { super(loader); }

    @Override protected HookTarget[] getTargets() {
        int sdk = Build.VERSION.SDK_INT;
        if (sdk < 31) return new HookTarget[0];
        var imeMethods = new ArrayList<Method>();
        if (sdk >= 37) {
            String owner = IME + "InputMethodBindingController";
            imeMainConnection = CakeReflection.findClass(owner + "$MainConnection", classLoader);
            imeVisibleConnection = CakeReflection.findClass(owner + "$VisibleConnection", classLoader);
            imeBackgroundConnection = CakeReflection.findClassIfExists(owner + "$BackgroundConnection", classLoader);
            imeMethods.addAll(imeBindingMethods(CakeReflection.findClass(owner, classLoader), imeBackgroundConnection != null));
            requireField(owner, "mCurImeIntent", Intent.class);
            deoptIfPresent(owner, "bindMainConnection", boolean.class);
            deoptIfPresent(owner, "bindIme", "com.android.internal.inputmethod.InputBindResult");
            deoptIfPresent(owner, "setImeVisibleOrReconnect", void.class);
            if (imeBackgroundConnection != null) deopt(method(owner, "setActive", void.class));
        } else {
            imeMethods.add(sdk <= 32
                    ? method(IME + "InputMethodManagerService", "bindCurrentInputMethodServiceLocked", boolean.class,
                            Intent.class, ServiceConnection.class, int.class)
                    : method(IME + "InputMethodBindingController", "bindCurrentInputMethodService", boolean.class,
                            ServiceConnection.class, int.class));
        }
        Method access = CakeReflection.findMethodExactIfExists(CakeReflection.findClass(ACCESSIBILITY, classLoader), "bindLocked");
        inlinedAccessibility = access == null;
        if (inlinedAccessibility) {
            var state = CakeReflection.findClass("com.android.server.accessibility.AccessibilityUserState", classLoader);
            if (!Set.class.isAssignableFrom(CakeReflection.findField(state, "mEnabledServices").getType()))
                throw new IllegalStateException("Accessibility enabled services contract");
        } else if (access.getReturnType() != void.class) throw new IllegalStateException("Accessibility binding result");
        Method managed = methodWithFallback(MANAGED, "registerServiceLocked", void.class,
                new Object[]{ComponentName.class, int.class, boolean.class}, new Object[]{int.class, ComponentName.class, boolean.class});
        Object[] wallpaperArgs = {sdk >= 36 ? "android.app.wallpaper.WallpaperDescription" : ComponentName.class,
                boolean.class, boolean.class, sdk <= 33 ? WALLPAPER + "$WallpaperData" : "com.android.server.wallpaper.WallpaperData",
                "android.os.IRemoteCallback"};
        Object[] extendedWallpaper = java.util.Arrays.copyOf(wallpaperArgs, wallpaperArgs.length + 1);
        extendedWallpaper[wallpaperArgs.length] = "android.app.WallpaperInfo";
        Method wallpaper = methodWithFallback(WALLPAPER, sdk >= 36 ? "bindWallpaperDescriptionLocked" : "bindWallpaperComponentLocked",
                boolean.class, wallpaperArgs, extendedWallpaper);
        wallpaperConnection = CakeReflection.findClass(WALLPAPER + "$WallpaperConnection", classLoader);
        Class<?> flags = sdk >= 34 ? long.class : int.class;
        contextBind = method("android.app.ContextImpl", "bindServiceCommon", boolean.class, Intent.class,
                ServiceConnection.class, flags, String.class, Handler.class, Executor.class, UserHandle.class);
        dispatcher = method("android.app.LoadedApk", "getServiceDispatcherCommon", CONNECTION,
                ServiceConnection.class, Context.class, Handler.class, Executor.class, flags);
        for (Method ime : imeMethods) deopt(ime);
        for (Method target : new Method[]{access, managed, wallpaper, contextBind, dispatcher}) if (target != null) deopt(target);
        for (Class<?> receiver : new Class<?>[]{Handler.class, Executor.class})
            deopt(method("android.app.LoadedApk", "getServiceDispatcher", CONNECTION, ServiceConnection.class,
                    Context.class, receiver, flags));
        deopt(method("android.app.ContextImpl", "bindServiceAsUser", boolean.class,
                Intent.class, ServiceConnection.class, int.class, UserHandle.class));
        deopt(method("android.app.ContextImpl", "bindServiceAsUser", boolean.class,
                Intent.class, ServiceConnection.class, int.class, Handler.class, UserHandle.class));
        if (imeBackgroundConnection != null || usesBindServiceFlags(imeMethods))
            deopt(method("android.app.ContextImpl", "bindServiceAsUser", boolean.class,
                    Intent.class, ServiceConnection.class, "android.content.Context$BindServiceFlags", UserHandle.class));
        var targets = new ArrayList<HookTarget>();
        for (Method ime : imeMethods) targets.add(outer(ime, chain -> source(chain, () -> ime(chain, sdk))));
        if (access != null) targets.add(outer(access, chain -> source(chain, () -> accessibility(chain.getThisObject()))));
        targets.addAll(List.of(outer(managed, chain -> source(chain, () -> managed(chain))),
                outer(wallpaper, chain -> source(chain, () -> wallpaper(chain, sdk)))));
        required = targets.size();
        return targets.toArray(new HookTarget[0]);
    }

    private void deoptIfPresent(String owner, String name, Object returns) {
        Method found = CakeReflection.findMethodExactIfExists(CakeReflection.findClass(owner, classLoader), name);
        if (found != null) deopt(method(owner, name, returns));
    }

    @Override protected void onHooked() {
        if (getInstalledHandleCount() == required)
            installInner(new Boundary(contextBind, this::transport, false), new Boundary(dispatcher, this::dispatcher, false));
        else unhook();
    }

    private Object source(Chain chain, java.util.function.Supplier<Binding> capture) throws Throwable {
        Binding current = null;
        if (isOperational()) try { current = capture.get(); }
        catch (Throwable ignored) { /* no binding evidence */ }
        Binding previous = ORIGIN.get();
        set(ORIGIN, current);
        try { return chain.proceed(); }
        finally { set(ORIGIN, previous); }
    }

    private Binding ime(Chain chain, int sdk) {
        Object owner = chain.getThisObject();
        Intent intent = (Intent) CakeReflection.getObjectField(owner, sdk >= 37 ? "mCurImeIntent" : "mCurIntent");
        Object connection = chain.getArgs().get(sdk <= 32 ? 1 : 0);
        if (intent == null) return null;
        if (sdk >= 37) {
            // Connections are published to the controller fields only after binding succeeds.
            if (!matchesImeConnection(owner, connection, imeMainConnection, imeVisibleConnection,
                    imeBackgroundConnection)) return null;
        } else if ((sdk <= 32 && chain.getArgs().get(0) != intent)
                || (connection != (sdk <= 32 ? owner : CakeReflection.getObjectField(owner, "mMainConnection"))
                        && connection != CakeReflection.getObjectField(owner, "mVisibleConnection"))) return null;
        int user = sdk >= 35 ? CakeReflection.getIntField(owner, "mUserId")
                : (int) CakeReflection.callMethod(CakeReflection.getObjectField(owner, "mSettings"), "getCurrentUserId");
        return new Binding(this, intent.getComponent(), user, "android.permission.BIND_INPUT_METHOD", owner,
                connection, intent, -1, null);
    }

    static List<Method> imeBindingMethods(Class<?> owner, boolean background) {
        Class<?> bindFlags = CakeReflection.findClassIfExists("android.content.Context$BindServiceFlags", owner.getClassLoader());
        Method flags = bindFlags == null ? null : CakeReflection.findMethodExactIfExists(owner, "bindConnection", ServiceConnection.class, bindFlags);
        Method primary = CakeReflection.findMethodExactIfExists(owner, "bindConnection", ServiceConnection.class, int.class);
        Method extended = CakeReflection.findMethodExactIfExists(owner, "bindConnection", ServiceConnection.class, long.class);
        if (flags != null) {
            if (flags.getReturnType() != boolean.class || primary != null || extended != null)
                throw new IllegalStateException("Unsupported IME binding contract: " + owner.getName());
            return List.of(flags);
        }
        if (primary == null) primary = CakeReflection.findMethodExact(owner, "bindConnection", ServiceConnection.class, int.class);
        // Android 17 builds ship either the int-only flow, the int+long background flow, or the BindServiceFlags flow.
        if (primary.getReturnType() != boolean.class || background != (extended != null)
                || (extended != null && extended.getReturnType() != boolean.class))
            throw new IllegalStateException("Unsupported IME binding contract: " + owner.getName());
        return extended == null ? List.of(primary) : List.of(primary, extended);
    }

    static boolean usesBindServiceFlags(List<Method> imeMethods) {
        for (Method method : imeMethods) {
            Class<?>[] params = method.getParameterTypes();
            if (params.length == 2 && "android.content.Context$BindServiceFlags".equals(params[1].getName())) return true;
        }
        return false;
    }

    static boolean matchesImeConnection(Object owner, Object connection, Class<?> main, Class<?> visible,
            Class<?> background) {
        return visible.isInstance(connection) || ((main.isInstance(connection) || (background != null && background.isInstance(connection)))
                && CakeReflection.getSurroundingThis(connection) == owner);
    }

    private Binding accessibility(Object owner) {
        Object state = ((WeakReference<?>) CakeReflection.getObjectField(owner, "mUserStateWeakReference")).get();
        ComponentName component = (ComponentName) CakeReflection.getObjectField(owner, "mComponentName");
        if (state == null || !((inlinedAccessibility ? CakeReflection.getObjectField(state, "mEnabledServices")
                : CakeReflection.callMethod(state, "getEnabledServicesLocked")) instanceof Set<?> enabled)
                || !enabled.contains(component)) return null;
        var info = (android.accessibilityservice.AccessibilityServiceInfo) CakeReflection.getObjectField(owner, "mAccessibilityServiceInfo");
        ServiceInfo target = info.getResolveInfo().serviceInfo;
        return new Binding(this, component, CakeReflection.getIntField(state, "mUserId"),
                "android.permission.BIND_ACCESSIBILITY_SERVICE", owner, owner,
                (Intent) CakeReflection.getObjectField(owner, "mIntent"), target.applicationInfo.uid, null);
    }

    private Binding managed(Chain chain) {
        var args = chain.getArgs();
        Object owner = chain.getThisObject();
        Object config = CakeReflection.getObjectField(owner, "mConfig");
        String permission = (String) CakeReflection.getObjectField(config, "bindPermission");
        if (!BIND_LISTENER.equals(permission) && !BIND_ASSISTANT.equals(permission)) return null;
        boolean userFirst = args.get(0) instanceof Integer;
        ComponentName component = (ComponentName) args.get(userFirst ? 1 : 0);
        int user = (int) args.get(userFirst ? 0 : 1);
        if ((boolean) args.get(2) || component == null
                || (!approved(owner, component.flattenToString(), user) && !approved(owner, component.getPackageName(), user)))
            return null;
        return new Binding(this, component, user, permission, owner, null, null, -1,
                (String) CakeReflection.getObjectField(config, "serviceInterface"));
    }

    private static boolean approved(Object owner, String item, int user) {
        return Boolean.TRUE.equals(CakeReflection.callMethod(owner, "isPackageOrComponentAllowed", item, user));
    }

    private Binding wallpaper(Chain chain, int sdk) {
        var args = chain.getArgs();
        Object owner = chain.getThisObject();
        Object data = args.get(3);
        ComponentName component = sdk >= 36 ? (ComponentName) CakeReflection.callMethod(args.get(0), "getComponent")
                : (ComponentName) args.get(0);
        if (component == null) component = (ComponentName) CakeReflection.getObjectField(owner, "mDefaultWallpaperComponent");
        return new Binding(this, component, CakeReflection.getIntField(data, "userId"), "android.permission.BIND_WALLPAPER",
                owner, null, null, -1, "android.service.wallpaper.WallpaperService", data);
    }

    private Object transport(Chain chain) throws Throwable {
        Binding source = ORIGIN.get();
        if (source == null && inlinedAccessibility && isOperational()) try {
            Object connection = chain.getArgs().get(1);
            if (CakeReflection.findClass(ACCESSIBILITY, classLoader).isInstance(connection))
                source = accessibility(connection);
        } catch (Throwable ignored) { /* no verified accessibility binding */ }
        Transport current = null;
        if (source != null && source.hook().isOperational()) try {
            var args = chain.getArgs();
            Intent intent = (Intent) args.get(0);
            Object connection = args.get(1);
            int user = ((UserHandle) args.get(6)).hashCode();
            if (args.get(3) == null && source.component() != null && source.user() == user
                    && source.component().equals(intent.getComponent()) && (source.intent() == null || source.intent() == intent)
                    && (source.action() == null || source.action().equals(intent.getAction()))) {
                int uid = source.uid();
                boolean matches = source.connection() == connection && connection != null;
                if (source.wallpaperData() != null && wallpaperConnection.isInstance(connection)
                        && CakeReflection.getSurroundingThis(connection) == source.owner()
                        && CakeReflection.getObjectField(connection, "mWallpaper") == source.wallpaperData()) {
                    uid = CakeReflection.getIntField(connection, "mClientUid");
                    matches = uid >= 0;
                } else if (source.connection() == null && source.wallpaperData() == null && connection != null) {
                    matches = CakeReflection.getSurroundingThis(connection) == source.owner();
                }
                if (matches) current = new Transport(source, intent, connection, uid);
            }
        } catch (Throwable ignored) { /* platform binding remains authoritative */ }
        Transport previous = TRANSPORT.get();
        set(TRANSPORT, current);
        try { return chain.proceed(); }
        finally { set(TRANSPORT, previous); }
    }

    private Object dispatcher(Chain chain) throws Throwable {
        Object result = chain.proceed();
        Transport current = TRANSPORT.get();
        if (current != null) try {
            if (chain.getArgs().get(0) == current.connection && result instanceof IInterface connection)
                current.dispatcher = connection.asBinder();
        } catch (Throwable ignored) { /* no transport identity */ }
        return result;
    }

    static Transport take(Intent intent, Object connection, int user) {
        Transport current = TRANSPORT.get();
        if (current == null || current.used || !current.source.hook().isOperational()
                || Binder.getCallingPid() != Process.myPid() || Binder.getCallingUid() != Process.SYSTEM_UID
                || current.intent != intent || user != current.source.user() || current.dispatcher == null
                || !(connection instanceof IInterface iface) || iface.asBinder() != current.dispatcher) return null;
        current.used = true;
        return current;
    }

    private static <T> void set(ThreadLocal<T> local, T value) {
        if (value == null) local.remove();
        else local.set(value);
    }

    private record Binding(NecessaryServiceBindingHook hook, ComponentName component, int user, String permission,
                           Object owner, Object connection, Intent intent, int uid, String action, Object wallpaperData) {
        Binding(NecessaryServiceBindingHook hook, ComponentName component, int user, String permission,
                Object owner, Object connection, Intent intent, int uid, String action) {
            this(hook, component, user, permission, owner, connection, intent, uid, action, null);
        }
    }

    static final class Transport {
        private final Binding source;
        private final Intent intent;
        private final Object connection;
        private final int uid;
        private android.os.IBinder dispatcher;
        private boolean used;

        Transport(Binding source, Intent intent, Object connection, int uid) {
            this.source = source;
            this.intent = intent;
            this.connection = connection;
            this.uid = uid;
        }

        boolean matches(ServiceInfo info, int user) {
            return source.hook().isOperational() && source.user() == user && info.applicationInfo != null
                    && (uid < 0 || uid == info.applicationInfo.uid) && Objects.equals(source.permission(), info.permission)
                    && source.component().equals(new ComponentName(info.packageName, info.name));
        }
    }
}
