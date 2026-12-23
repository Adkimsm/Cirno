package io.github.adkimsm.cirno.hooks.android.activity;

import android.os.Binder;
import android.os.Build;
import android.os.Bundle;
import android.os.IBinder;

import io.github.libxposed.api.XposedInterface.Chain;
import io.github.adkimsm.cirno.binder.HookInteractionService;
import io.github.adkimsm.cirno.binder.InteractionProtocol;
import io.github.adkimsm.cirno.framework.HookTarget;
import io.github.adkimsm.cirno.reflect.CakeReflection;

/** WMS captures success evidence only; package queries and recovery run on the Binder endpoint. */
public final class TileWindowTokenHook extends ComponentGateHook {
    public TileWindowTokenHook(ClassLoader loader) { super(loader); }

    @Override protected HookTarget[] getTargets() {
        int sdk = Build.VERSION.SDK_INT;
        if (sdk < 31) return new HookTarget[0];
        String wm = "com.android.server.wm.";
        requireField(wm + "WindowManagerService", "mRoot", wm + "RootWindowContainer");
        requireField(wm + "WindowManagerService", "mGlobalLock", wm + "WindowManagerGlobalLock");
        requireField(wm + "WindowToken", "windowType", int.class);
        method(wm + "RootWindowContainer", "getWindowToken", wm + "WindowToken", IBinder.class);
        method(wm + "WindowContainer", "getDisplayContent", wm + "DisplayContent");
        verifyDisplay(CakeReflection.findClass(wm + "DisplayContent", classLoader));
        var add = method(wm + "WindowManagerService", "addWindowToken", void.class,
                IBinder.class, int.class, int.class, Bundle.class);
        deopt(add);
        var remove = method(wm + "WindowManagerService", "removeWindowToken", void.class, IBinder.class, int.class);
        deopt(remove);
        return new HookTarget[]{outer(add, this::add), outer(remove, this::remove)};
    }

    @Override protected void onHooked() {
        if (getInstalledHandleCount() == 2) installInner(); else unhook();
    }

    static void verifyDisplay(Class<?> display) {
        var getter = CakeReflection.findMethodExactIfExists(display, "getDisplayId");
        if (getter != null ? getter.getReturnType() != int.class
                : CakeReflection.findField(display, "mDisplayId").getType() != int.class)
            throw new IllegalStateException("Unsupported display identity: " + display.getName());
    }

    static int displayId(Object display) {
        if (CakeReflection.findMethodExactIfExists(display.getClass(), "getDisplayId") != null)
            return (int) CakeReflection.callMethod(display, "getDisplayId");
        return CakeReflection.getIntField(display, "mDisplayId");
    }

    private Object remove(Chain chain) throws Throwable {
        Object result = chain.proceed();
        if (isOperational()) try { HookInteractionService.removeTileWindow((IBinder) chain.getArgs().get(0)); }
        catch (Throwable ignored) { /* retain platform removal */ }
        return result;
    }

    private Object add(Chain chain) throws Throwable {
        Object[] forwarded = null;
        Object evidence = null;
        try {
            var args = chain.getArgs();
            if (args.get(3) instanceof Bundle options && options.containsKey(InteractionProtocol.TILE_CANDIDATE_MARKER)) {
                Bundle clean = new Bundle(options);
                forwarded = args.toArray();
                forwarded[3] = clean;
                IBinder nonce = null;
                boolean wasNull = false;
                try {
                    nonce = clean.getBinder(InteractionProtocol.TILE_CANDIDATE_MARKER);
                    wasNull = clean.getBoolean(InteractionProtocol.TILE_NULL_OPTIONS);
                } finally {
                    clean.remove(InteractionProtocol.TILE_CANDIDATE_MARKER);
                    clean.remove(InteractionProtocol.TILE_NULL_OPTIONS);
                }
                if (wasNull && clean.isEmpty()) forwarded[3] = null;
                int qsType = (int) CakeReflection.getStaticObjectField(android.view.WindowManager.LayoutParams.class, "TYPE_QS_DIALOG");
                if (isOperational() && (int) args.get(1) == qsType)
                    evidence = HookInteractionService.tileWindowCandidate(nonce, (IBinder) args.get(0),
                            Binder.getCallingUid(), Binder.getCallingPid());
            }
        } catch (Throwable ignored) { /* invalid markers cannot grant permission */ }
        Object result = forwarded == null ? chain.proceed() : chain.proceed(forwarded);
        if (evidence != null && isOperational()) try {
            Object wms = chain.getThisObject();
            synchronized (CakeReflection.getObjectField(wms, "mGlobalLock")) {
                Object window = CakeReflection.callMethod(CakeReflection.getObjectField(wms, "mRoot"),
                        "getWindowToken", chain.getArgs().get(0));
                int qsType = (int) CakeReflection.getStaticObjectField(android.view.WindowManager.LayoutParams.class, "TYPE_QS_DIALOG");
                Object display = window == null ? null : CakeReflection.callMethod(window, "getDisplayContent");
                if (window != null && display != null && CakeReflection.getIntField(window, "windowType") == qsType
                        && displayId(display) == (int) chain.getArgs().get(2))
                    HookInteractionService.confirmTileWindow(evidence, wms, window);
            }
        } catch (Throwable ignored) { /* normal return without a real token is not success evidence */ }
        return result;
    }
}
