package io.github.adkimsm.cirno.probe;

import android.app.PendingIntent;
import android.content.ComponentName;
import android.content.Intent;
import android.os.Build;

/** On SDK 34+ the click PI deliberately targets the separate caller probe. */
public final class ActivityProbeTile extends ProbeTile {
    @Override public void onStartListening() {
        super.onStartListening();
        if (Build.VERSION.SDK_INT >= 34 && getQsTile() != null) {
            var intent = new Intent().setComponent(new ComponentName("io.github.adkimsm.cirno.probe.caller",
                    CallerActivity.class.getName())).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            var pending = PendingIntent.getActivity(this, 701, intent,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            getQsTile().setActivityLaunchForClick(pending);
            getQsTile().updateTile();
        }
    }
}
