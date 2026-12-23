package io.github.adkimsm.cirno.hooks.android.activity;

import android.content.Intent;
import android.os.Binder;
import android.os.Build;
import android.os.Bundle;
import android.os.IBinder;

import java.util.ArrayList;
import java.util.List;

import io.github.libxposed.api.XposedInterface.Chain;
import io.github.adkimsm.cirno.binder.HookInteractionService;
import io.github.adkimsm.cirno.binder.HookInteractionService.DispatchAuthorization;
import io.github.adkimsm.cirno.binder.InteractionProtocol;
import io.github.adkimsm.cirno.framework.HookTarget;
import io.github.adkimsm.cirno.reflect.CakeReflection;

public final class ShareActivityDispatchHook extends ComponentGateHook {
    private static final ThreadLocal<Dispatch> CURRENT = new ThreadLocal<>();

    public ShareActivityDispatchHook(ClassLoader loader) { super(loader); }

    public static Object[] senderArgs(int sdk) {
        var args = new ArrayList<Object>(List.of("android.app.IApplicationThread", String.class, Intent.class,
                String.class, IBinder.class, String.class, int.class, int.class, "android.app.ProfilerInfo", Bundle.class));
        if (sdk <= 32) args.add(IBinder.class);
        args.addAll(List.of(boolean.class, int.class));
        return args.toArray();
    }

    public static Object[] userSenderArgs() {
        return new Object[]{"android.app.IApplicationThread", String.class, String.class, Intent.class,
                String.class, IBinder.class, String.class, int.class, int.class, "android.app.ProfilerInfo", Bundle.class, int.class};
    }

    @Override protected HookTarget[] getTargets() {
        int sdk = Build.VERSION.SDK_INT;
        if (sdk < 31) return new HookTarget[0];
        var method = method("com.android.server.wm.ActivityTaskManagerService", "startActivityAsCaller", int.class, senderArgs(sdk));
        var user = method("com.android.server.wm.ActivityTaskManagerService", "startActivityAsUser", int.class, userSenderArgs());
        deopt(method);
        deopt(user);
        return new HookTarget[]{outer(method, chain -> send(chain, false)), outer(user, chain -> send(chain, true))};
    }

    @Override protected void onHooked() {
        if (getInstalledHandleCount() == 2) installInner();
        else unhook();
    }

    private Object send(Chain chain, boolean asUser) throws Throwable {
        Object[] forwarded = null;
        Dispatch next = null;
        try {
            var args = chain.getArgs();
            int optionsIndex = asUser ? 10 : 9;
            if (args.get(optionsIndex) instanceof Bundle options && (options.containsKey(InteractionProtocol.SEND_MARKER)
                    || options.containsKey(InteractionProtocol.NULL_SEND_OPTIONS) || options.containsKey(InteractionProtocol.SOURCE_MARKER))) {
                var clean = new Bundle(options);
                forwarded = args.toArray();
                forwarded[optionsIndex] = clean;
                IBinder operation;
                IBinder source;
                boolean wasNull;
                try {
                    operation = clean.getBinder(InteractionProtocol.SEND_MARKER);
                    source = asUser ? clean.getBinder(InteractionProtocol.SOURCE_MARKER) : (IBinder) args.get(4);
                    wasNull = clean.getBoolean(InteractionProtocol.NULL_SEND_OPTIONS);
                } finally {
                    clean.remove(InteractionProtocol.SEND_MARKER);
                    clean.remove(InteractionProtocol.NULL_SEND_OPTIONS);
                    clean.remove(InteractionProtocol.SOURCE_MARKER);
                }
                if (wasNull && clean.isEmpty()) forwarded[optionsIndex] = null;
                if (isOperational() && operation != null && (asUser || Build.VERSION.SDK_INT > 32 || args.get(10) == null)) {
                    int uid = Binder.getCallingUid(), pid = Binder.getCallingPid();
                    var authorization = HookInteractionService.claimShare(chain.getThisObject(), operation, source,
                            (Intent) args.get(asUser ? 3 : 2), (String) args.get(asUser ? 4 : 3),
                            (int) args.get(args.size() - 1), uid, pid, args.get(0), asUser);
                    if (authorization != null) next = new Dispatch(chain.getThisObject(), source, uid, pid, authorization, asUser);
                }
            }
        } catch (Throwable ignored) { /* unverified request keeps the original platform decision */ }
        Dispatch previous = CURRENT.get();
        set(next);
        boolean accepted = false;
        try {
            Object result = forwarded == null ? chain.proceed() : chain.proceed(forwarded);
            accepted = result instanceof Integer code && code >= 0;
            return result;
        } finally {
            set(previous);
            if (next != null) try { next.authorization.finish(accepted); }
            catch (Throwable ignored) { /* do not replace the platform result */ }
        }
    }

    static DispatchAuthorization take(Object starter, Object request, IBinder source, int uid, int pid) {
        Dispatch entry = CURRENT.get();
        if (entry == null || entry.used || (!entry.asUser && entry.token != source) || entry.uid != uid || entry.pid != pid
                || entry.atm != CakeReflection.getObjectField(starter, "mService")
                || !(entry.asUser ? "startActivityAsUser" : "startActivityAsCaller")
                        .equals(CakeReflection.getObjectField(request, "reason"))) return null;
        entry.used = true;
        return entry.authorization;
    }

    private static void set(Dispatch dispatch) {
        if (dispatch == null) CURRENT.remove();
        else CURRENT.set(dispatch);
    }

    private static final class Dispatch {
        final Object atm;
        final IBinder token;
        final int uid, pid;
        final DispatchAuthorization authorization;
        final boolean asUser;
        boolean used;

        Dispatch(Object atm, IBinder token, int uid, int pid, DispatchAuthorization authorization, boolean asUser) {
            this.atm = atm;
            this.token = token;
            this.uid = uid;
            this.pid = pid;
            this.authorization = authorization;
            this.asUser = asUser;
        }
    }
}
