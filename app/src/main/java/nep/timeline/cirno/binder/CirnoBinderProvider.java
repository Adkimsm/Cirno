package nep.timeline.cirno.binder;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import android.os.IBinder;
import android.os.Process;
import android.os.RemoteException;

import nep.timeline.cirno.BuildConfig;

public class CirnoBinderProvider extends ContentProvider {
    private static final Object lock = new Object();
    private static volatile IBinder cachedBinder;
    private static volatile String cachedStatusSnapshot;
    private static volatile IBinder.DeathRecipient deathRecipient;
    private static final Object interactionLock = new Object();
    private static InteractionBinding interactionBinding;
    private static long interactionPublicationEpoch;

    @Override
    public boolean onCreate() {
        return true;
    }

    @Override
    public Bundle call(String method, String arg, Bundle extras) {
        if ("register".equals(method)) {
            if (Binder.getCallingUid() != Process.SYSTEM_UID) {
                throw new SecurityException("only system uid can register hook binder");
            }
            if (extras == null) {
                return null;
            }
            IBinder binder = extras.getBinder("hook_service");
            String snapshot = extras.getString("status_snapshot");
            try {
                if (BuildConfig.DEBUG && extras.containsKey(InteractionProtocol.BINDER_KEY)
                        && "android".equals(getCallingPackage())) {
                    publishInteraction(extras.getBinder(InteractionProtocol.BINDER_KEY),
                            extras.getLong(InteractionProtocol.PUBLICATION_EPOCH));
                }
            } catch (RuntimeException ignored) {
                // Registering the optional channel must not affect the management Binder.
            }
            synchronized (lock) {
                clearLocked();
                if (binder != null) {
                    cachedBinder = binder;
                    cachedStatusSnapshot = snapshot;
                    deathRecipient = () -> {
                        synchronized (lock) {
                            clearLocked();
                        }
                    };
                    try {
                        binder.linkToDeath(deathRecipient, 0);
                    } catch (RemoteException e) {
                        clearLocked();
                    }
                }
            }
            return null;
        }
        if ("get".equals(method)) {
            if (getContext() != null && Binder.getCallingUid() != getContext().getApplicationInfo().uid) {
                throw new SecurityException("only manager app uid can query hook binder");
            }
            Bundle result = new Bundle();
            synchronized (lock) {
                if (cachedBinder != null) {
                    result.putBinder("hook_service", cachedBinder);
                }
                if (cachedStatusSnapshot != null) {
                    result.putString("status_snapshot", cachedStatusSnapshot);
                }
            }
            return result;
        }
        if (InteractionProtocol.GET_METHOD.equals(method)) {
            if (!BuildConfig.DEBUG) return null;
            int uid = Binder.getCallingUid();
            InteractionHost host = InteractionHost.fromPackage(getCallingPackage());
            if (host == null || getContext() == null) throw new SecurityException("unrecognized interaction host");
            long identity = Binder.clearCallingIdentity();
            try {
                boolean installed = false;
                for (var candidate : InteractionHost.values()) {
                    if (!candidate.packageName.equals(host.packageName)) continue;
                    try {
                        ApplicationInfo app = candidate.installedIdentity(getContext());
                        if (app != null && app.uid == uid) { installed = true; break; }
                    } catch (PackageManager.NameNotFoundException ignored) { /* another fixed host may be installed */ }
                }
                if (!installed) throw new SecurityException("unrecognized interaction UID");
            } finally {
                Binder.restoreCallingIdentity(identity);
            }
            Bundle result = new Bundle();
            synchronized (interactionLock) {
                if (interactionBinding != null && interactionBinding.binder.isBinderAlive()) {
                    result.putBinder(InteractionProtocol.BINDER_KEY, interactionBinding.binder);
                }
            }
            return result;
        }
        return null;
    }

    private static void publishInteraction(IBinder binder, long epoch) {
        synchronized (interactionLock) {
            if (binder == null || epoch <= 0 || epoch < interactionPublicationEpoch) return;
            InteractionBinding old = interactionBinding;
            if (old != null && (old.binder == binder || epoch == interactionPublicationEpoch)) return;
            InteractionBinding next = new InteractionBinding(binder);
            try {
                binder.linkToDeath(next, 0);
            } catch (RemoteException ignored) {
                return;
            }
            interactionPublicationEpoch = epoch;
            interactionBinding = next;
            if (old != null) old.binder.unlinkToDeath(old, 0);
        }
    }

    private static final class InteractionBinding implements IBinder.DeathRecipient {
        private final IBinder binder;

        private InteractionBinding(IBinder binder) { this.binder = binder; }

        @Override public void binderDied() {
            synchronized (interactionLock) {
                if (interactionBinding == this) interactionBinding = null;
            }
        }
    }

    public static ICirnoService getHookService() {
        // 持锁读取，避免与 call("register")/死亡回调中的 clearLocked() 竞争：
        // 防止 isBinderAlive() 检查与 asInterface() 之间 binder 被置 null 后返回陈旧代理
        synchronized (lock) {
            IBinder binder = cachedBinder;
            if (binder == null || !binder.isBinderAlive()) {
                return null;
            }
            return ICirnoService.Stub.asInterface(binder);
        }
    }

    public static String getCachedStatusSnapshot() {
        return cachedStatusSnapshot;
    }

    private static void clearLocked() {
        if (cachedBinder != null && deathRecipient != null) {
            cachedBinder.unlinkToDeath(deathRecipient, 0);
        }
        cachedBinder = null;
        cachedStatusSnapshot = null;
        deathRecipient = null;
    }

    @Override public Cursor query(Uri uri, String[] projection, String selection, String[] selectionArgs, String sortOrder) { return null; }
    @Override public String getType(Uri uri) { return null; }
    @Override public Uri insert(Uri uri, ContentValues values) { return null; }
    @Override public int delete(Uri uri, String selection, String[] selectionArgs) { return 0; }
    @Override public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) { return 0; }
}
