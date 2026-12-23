package io.github.adkimsm.cirno.probe;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.Context;
import android.widget.RemoteViews;

/** Exercises the launcher's real RemoteViews PI sender, independent of the creator/target app. */
public final class ProbeWidget extends AppWidgetProvider {
    @Override public void onUpdate(Context context, AppWidgetManager manager, int[] ids) {
        for (int id : ids) {
            var views = new RemoteViews(context.getPackageName(), android.R.layout.simple_list_item_1);
            views.setTextViewText(android.R.id.text1, "Cirno probe: open target");
            views.setOnClickPendingIntent(android.R.id.text1, PendingIntent.getActivity(context, id,
                    Probe.target(TargetActivity.class), PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE));
            manager.updateAppWidget(id, views);
        }
        Probe.event("caller widget updated");
    }
}
