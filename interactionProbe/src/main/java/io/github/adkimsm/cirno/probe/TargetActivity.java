package io.github.adkimsm.cirno.probe;

import android.app.Activity;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Build;
import android.os.Bundle;

public class TargetActivity extends Activity {
    private final BroadcastReceiver dynamic = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) { Probe.event("target dynamic receiver"); }
    };
    private boolean registered;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        Probe.event("target activity create: " + getClass().getSimpleName());
        var page = Probe.page(this, "Target probe");
        Probe.button(page, "Return RESULT_OK", () -> { setResult(RESULT_OK); finish(); });
        Probe.button(page, "Register dynamic receiver and go home", () -> {
            if (!registered) {
                if (Build.VERSION.SDK_INT >= 33) registerReceiver(dynamic, new IntentFilter(Probe.RECEIVE), Context.RECEIVER_EXPORTED);
                else registerReceiver(dynamic, new IntentFilter(Probe.RECEIVE));
                registered = true;
            }
            startActivity(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME));
        });
        Probe.button(page, "Post target-created Activity notification", () -> {
            var pi = PendingIntent.getActivity(this, 100, Probe.target(TargetActivity.class),
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            Probe.notify(this, 100, pi, null, false);
        });
        if (Build.VERSION.SDK_INT >= 33) requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 1);
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        Probe.event("target activity newIntent: " + getClass().getSimpleName());
    }

    @Override protected void onResume() { super.onResume(); Probe.event("target activity resume"); }
    @Override protected void onStop() { Probe.event("target activity stop"); super.onStop(); }
    @Override protected void onDestroy() {
        if (registered) unregisterReceiver(dynamic);
        Probe.event("target activity destroy");
        super.onDestroy();
    }
}
