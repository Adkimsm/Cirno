package io.github.adkimsm.cirno.probe;

import android.app.Activity;
import android.app.PendingIntent;
import android.content.ComponentName;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;

public final class CallerActivity extends Activity {
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ServiceConnection connection = new ServiceConnection() {
        @Override public void onServiceConnected(ComponentName component, IBinder binder) { Probe.event("caller service connected"); }
        @Override public void onServiceDisconnected(ComponentName component) { Probe.event("caller service disconnected"); }
        @Override public void onNullBinding(ComponentName component) { Probe.event("caller null binding"); }
        @Override public void onBindingDied(ComponentName component) { Probe.event("caller binding died"); }
    };
    private boolean bound;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        var page = Probe.page(this, "Caller probe");
        Probe.button(page, "Foreground Activity forResult", this::activity);
        Probe.button(page, "Background Activity in 5s: press Home", () -> later(this::activity));
        Probe.button(page, "Implicit Activity", () -> startActivity(new Intent(Probe.OPEN).setPackage(Probe.TARGET)));
        Probe.button(page, "Selector Activity", () -> {
            var intent = new Intent();
            intent.setSelector(new Intent(Probe.OPEN).setPackage(Probe.TARGET));
            startActivity(intent);
        });
        Probe.button(page, "Foreground ordinary Service", this::service);
        Probe.button(page, "Background ordinary Service in 5s: press Home", () -> later(this::service));
        Probe.button(page, "Foreground bind", this::bind);
        Probe.button(page, "Background bind in 5s: press Home", () -> later(this::bind));
        Probe.button(page, "Unbind", () -> { if (bound) { unbindService(connection); bound = false; } });
        Probe.button(page, "Post Activity body and action", () -> {
            var pi = activityPi(1);
            Probe.notify(this, 1, pi, pi, false);
        });
        Probe.button(page, "Post ordinary Service body and action", () -> {
            var pi = PendingIntent.getService(this, 2, Probe.target(TargetService.class),
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            Probe.notify(this, 2, pi, pi, false);
        });
        Probe.button(page, "Post reply to receiver", () -> {
            var pi = PendingIntent.getBroadcast(this, 3, Probe.target(TargetReceiver.class).setAction(Probe.RECEIVE),
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_MUTABLE);
            Probe.notify(this, 3, activityPi(30), pi, true);
        });
        Probe.button(page, "Post implicit broadcast fan-out", () -> {
            var pi = PendingIntent.getBroadcast(this, 4, new Intent(Probe.RECEIVE).setPackage(Probe.TARGET),
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            Probe.notify(this, 4, pi, pi, false);
        });
        Probe.button(page, "Post two-Activity stack", () -> {
            var pi = PendingIntent.getActivities(this, 5, new Intent[]{
                    Probe.target(TargetActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), Probe.target(SecondActivity.class)},
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            Probe.notify(this, 5, pi, null, false);
        });
        Probe.button(page, "Post custom RemoteViews Activity", () -> {
            var pi = PendingIntent.getActivity(this, 7, Probe.target(TargetActivity.class),
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_MUTABLE | Intent.FILL_IN_COMPONENT);
            var views = new android.widget.RemoteViews(getPackageName(), android.R.layout.simple_list_item_1);
            views.setTextViewText(android.R.id.text1, "RemoteViews: launch target Activity");
            views.setOnClickPendingIntent(android.R.id.text1, pi);
            var manager = getSystemService(android.app.NotificationManager.class);
            manager.createNotificationChannel(new android.app.NotificationChannel(Probe.CHANNEL, "Interaction probe",
                    android.app.NotificationManager.IMPORTANCE_DEFAULT));
            manager.notify(7, new android.app.Notification.Builder(this, Probe.CHANNEL)
                    .setSmallIcon(android.R.drawable.ic_dialog_info).setContentTitle("Custom RemoteViews")
                    .setCustomContentView(views).build());
        });
        Probe.button(page, "Post one-shot Activity notification", () -> Probe.notify(this, 8,
                PendingIntent.getActivity(this, 8, Probe.target(TargetActivity.class),
                        PendingIntent.FLAG_CANCEL_CURRENT | PendingIntent.FLAG_ONE_SHOT | PendingIntent.FLAG_IMMUTABLE), null, false));
        Probe.button(page, "Post registered-only broadcast", () -> {
            var pi = PendingIntent.getBroadcast(this, 9, new Intent(Probe.RECEIVE).setPackage(Probe.TARGET)
                    .addFlags(Intent.FLAG_RECEIVER_REGISTERED_ONLY), PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            Probe.notify(this, 9, pi, pi, false);
        });
        Probe.button(page, "Pin launcher Widget", () -> {
            var manager = getSystemService(android.appwidget.AppWidgetManager.class);
            Probe.event("caller widget pin supported=" + manager.isRequestPinAppWidgetSupported());
            if (manager.isRequestPinAppWidgetSupported())
                manager.requestPinAppWidget(new ComponentName(this, ProbeWidget.class), null, null);
        });
        Probe.button(page, "Post selector broadcast", () -> {
            Intent intent = new Intent("probe.OUTER");
            intent.setSelector(new Intent(Probe.RECEIVE).setPackage(Probe.TARGET));
            var pi = PendingIntent.getBroadcast(this, 10, intent, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            Probe.notify(this, 10, pi, pi, false);
        });
        Probe.button(page, "Post replace-pending broadcast", () -> {
            var pi = PendingIntent.getBroadcast(this, 11, new Intent(Probe.RECEIVE).setPackage(Probe.TARGET)
                    .addFlags(Intent.FLAG_RECEIVER_REPLACE_PENDING), PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            Probe.notify(this, 11, pi, pi, false);
        });
        Probe.button(page, "Send own Activity PI in background after 5s", () -> later(() -> {
            try { activityPi(6).send(); Probe.event("caller background PI returned"); }
            catch (PendingIntent.CanceledException error) { Probe.event("caller PI canceled"); }
        }));
        Probe.button(page, "Sharesheet: select target probe", () -> startActivity(Intent.createChooser(
                new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, "Probe"), "Choose probe")));
        if (Build.VERSION.SDK_INT >= 33) requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 1);
    }

    private PendingIntent activityPi(int request) {
        return PendingIntent.getActivity(this, request, Probe.target(TargetActivity.class),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private void later(Runnable action) {
        handler.postDelayed(() -> {
            Probe.event("caller delayed operation begins");
            try { action.run(); }
            catch (RuntimeException error) { Probe.event("caller exception: " + error.getClass().getSimpleName()); }
        }, 5_000L);
    }

    private void activity() { startActivityForResult(Probe.target(TargetActivity.class), 71); Probe.event("caller Activity returned"); }
    private void service() { Probe.event("caller startService returned=" + (startService(Probe.target(TargetService.class)) != null)); }
    private void bind() { bound = bindService(Probe.target(TargetService.class), connection, BIND_AUTO_CREATE); Probe.event("caller bind returned=" + bound); }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        Probe.event("caller activity result request=" + request + " result=" + result);
    }

    @Override protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        if (bound) unbindService(connection);
        super.onDestroy();
    }
}
