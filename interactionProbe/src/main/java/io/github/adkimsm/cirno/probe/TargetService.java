package io.github.adkimsm.cirno.probe;

import android.app.Service;
import android.content.Intent;
import android.os.Binder;
import android.os.IBinder;

public final class TargetService extends Service {
    private final IBinder binder = new Binder();
    @Override public void onCreate() { super.onCreate(); Probe.event("target service create"); }
    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        Probe.event("target service start id=" + startId);
        stopSelf(startId);
        return START_NOT_STICKY;
    }
    @Override public IBinder onBind(Intent intent) { Probe.event("target service bind"); return binder; }
    @Override public boolean onUnbind(Intent intent) { Probe.event("target service unbind"); return false; }
    @Override public void onDestroy() { Probe.event("target service destroy"); super.onDestroy(); }
}
