package io.github.adkimsm.cirno.probe;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

public class TargetReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context context, Intent intent) {
        Probe.event("target manifest receiver: " + getClass().getSimpleName());
        setResultCode(71);
    }
}
