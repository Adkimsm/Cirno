package io.github.adkimsm.cirno.hooks.android.audio;

import android.content.ComponentName;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.os.IBinder;
import android.os.IInterface;

import io.github.adkimsm.cirno.reflect.CakeReflection;
import io.github.adkimsm.cirno.services.BackgroundStartRuntime;
import io.github.adkimsm.cirno.services.ProcessService;
import io.github.adkimsm.cirno.services.ProcessIdentityAdapter;

/** Installed Bluetooth identity is queried off platform locks; dispatch only reads the snapshot. */
public final class BluetoothMediaSource {
    private static final String PACKAGE = "com.android.bluetooth";
    private static volatile Installed installed;
    private static final java.util.concurrent.atomic.AtomicLong revision = new java.util.concurrent.atomic.AtomicLong();

    private BluetoothMediaSource() {}

    private record Installed(int uid, String process, long version, long epoch) {}
    record Caller(Installed installed, Object process, IBinder thread, long startSeq, int pid) {
        @Override public boolean equals(Object other) {
            return other instanceof Caller caller && installed == caller.installed && process == caller.process
                    && thread == caller.thread && startSeq == caller.startSeq && pid == caller.pid;
        }

        @Override public int hashCode() { return System.identityHashCode(process) ^ System.identityHashCode(installed) ^ pid; }
    }

    public static void invalidate() {
        synchronized (revision) { revision.incrementAndGet(); installed = null; }
    }

    public static void refresh(Context context) {
        long query;
        synchronized (revision) { query = revision.incrementAndGet(); installed = null; }
        long epoch = BackgroundStartRuntime.currentEpoch();
        try {
            PackageManager pm = context.getPackageManager();
            int flags = PackageManager.MATCH_DIRECT_BOOT_AWARE | PackageManager.MATCH_DIRECT_BOOT_UNAWARE;
            var app = pm.getApplicationInfo(PACKAGE, flags);
            var service = pm.getServiceInfo(new ComponentName(PACKAGE,
                    "com.android.bluetooth.btservice.AdapterService"), flags);
            int bluetoothUid = CakeReflection.getStaticIntField(android.os.Process.class, "BLUETOOTH_UID");
            if (!matchesApp(app.packageName, app.uid, app.flags, app.enabled, bluetoothUid)
                    || service.applicationInfo == null || service.applicationInfo.uid != app.uid
                    || !PACKAGE.equals(service.packageName) || !service.enabled || service.processName == null
                    || pm.checkPermission("android.permission.BLUETOOTH_STACK", PACKAGE) != PackageManager.PERMISSION_GRANTED
                    || pm.checkPermission("android.permission.MEDIA_CONTENT_CONTROL", PACKAGE) != PackageManager.PERMISSION_GRANTED)
                return;
            var next = new Installed(app.uid, service.processName,
                    CakeReflection.getLongField(app, "longVersionCode"), epoch);
            synchronized (revision) {
                if (epoch == BackgroundStartRuntime.currentEpoch() && revision.get() == query) installed = next;
            }
        } catch (Throwable ignored) {
            // Missing or modified Bluetooth contracts do not grant hardware authority.
        }
    }

    static boolean matchesApp(String pkg, int uid, int flags, boolean enabled, int bluetoothUid) {
        return PACKAGE.equals(pkg) && enabled && uid == bluetoothUid
                && (flags & (ApplicationInfo.FLAG_SYSTEM | ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0;
    }

    static Caller capture(int uid, int pid) {
        var snapshot = installed;
        if (snapshot == null || snapshot.epoch() != BackgroundStartRuntime.currentEpoch()
                || uid != snapshot.uid() || pid <= 0) return null;
        var process = ProcessService.getProcessRecord(snapshot.process(), uid);
        if (process == null || process.getPid() != pid || !PACKAGE.equals(process.getPackageName())) return null;
        Object raw = process.getSystemRecord();
        var app = (ApplicationInfo) CakeReflection.getObjectField(raw, "info");
        if (app == null || app.uid != uid || !PACKAGE.equals(app.packageName)
                || CakeReflection.getLongField(app, "longVersionCode") != snapshot.version()
                || !(ProcessIdentityAdapter.thread(raw) instanceof IInterface thread)) return null;
        IBinder binder = thread.asBinder();
        long sequence = ProcessIdentityAdapter.startSeq(raw);
        return binder != null && binder.isBinderAlive() && sequence > 0
                ? new Caller(snapshot, raw, binder, sequence, pid) : null;
    }

    static boolean current(Caller caller, int uid, int pid) {
        if (caller == null || caller.installed() != installed || caller.pid() != pid) return false;
        var actual = capture(uid, pid);
        return actual != null && actual.process() == caller.process() && actual.thread() == caller.thread()
                && actual.startSeq() == caller.startSeq();
    }
}
