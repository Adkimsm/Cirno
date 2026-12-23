package io.github.adkimsm.cirno.probe;

import android.app.Activity;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.RemoteInput;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.os.Process;
import android.os.SystemClock;
import android.util.Log;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;

/** Build :interactionProbe:assembleDebug; install the caller and target APKs separately. */
final class Probe {
    static final String TARGET = "io.github.adkimsm.cirno.probe.target";
    static final String OPEN = "io.github.adkimsm.cirno.probe.OPEN";
    static final String RECEIVE = "io.github.adkimsm.cirno.probe.RECEIVE";
    static final String CHANNEL = "interaction";

    private Probe() {}

    static Intent target(Class<?> type) {
        return new Intent().setComponent(new ComponentName(TARGET, type.getName()));
    }

    static void event(String value) {
        // No Intent extras, reply text, URI, operation token or attachment contents are logged.
        Log.i("CirnoInteractionProbe", "t=" + SystemClock.elapsedRealtime() + " uid=" + Process.myUid()
                + " pid=" + Process.myPid() + " " + value);
    }

    static LinearLayout page(Activity activity, String title) {
        activity.setTitle(title);
        var scroll = new ScrollView(activity);
        var column = new LinearLayout(activity);
        column.setOrientation(LinearLayout.VERTICAL);
        int padding = (int) (16 * activity.getResources().getDisplayMetrics().density);
        column.setPadding(padding, padding, padding, padding);
        scroll.addView(column);
        activity.setContentView(scroll);
        return column;
    }

    static void button(LinearLayout page, String title, Runnable action) {
        var button = new Button(page.getContext());
        button.setText(title);
        button.setOnClickListener(view -> {
            event("caller begin: " + title);
            try { action.run(); }
            catch (RuntimeException error) { event("caller exception: " + error.getClass().getSimpleName()); }
        });
        page.addView(button);
    }

    static void notify(Context context, int id, PendingIntent body, PendingIntent action, boolean reply) {
        var manager = context.getSystemService(NotificationManager.class);
        manager.createNotificationChannel(new NotificationChannel(CHANNEL, "Interaction probe", NotificationManager.IMPORTANCE_DEFAULT));
        var builder = new Notification.Builder(context, CHANNEL).setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle("Cirno probe " + id).setContentText("Freeze the target before using this operation")
                .setContentIntent(body).setAutoCancel(false);
        if (action != null) {
            var item = new Notification.Action.Builder(null, reply ? "Reply" : "Action", action);
            if (reply) item.addRemoteInput(new RemoteInput.Builder("reply").setLabel("Probe reply").build());
            builder.addAction(item.build());
        }
        manager.notify(id, builder.build());
        event("notification posted id=" + id + " creator=" + context.getPackageName());
    }
}
