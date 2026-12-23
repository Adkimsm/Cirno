package io.github.adkimsm.cirno.probe;

import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

/** Records first delivery and passive listening without opening an Activity. */
public class ProbeTile extends TileService {
    @Override public void onCreate() {
        super.onCreate();
        Probe.event(getClass().getSimpleName() + " create");
    }

    @Override public void onTileAdded() { Probe.event(getClass().getSimpleName() + " added"); }
    @Override public void onTileRemoved() { Probe.event(getClass().getSimpleName() + " removed"); }

    @Override public void onStartListening() {
        Probe.event(getClass().getSimpleName() + " listening");
        Tile tile = getQsTile();
        if (tile != null) {
            tile.setState(Tile.STATE_ACTIVE);
            tile.updateTile();
        }
    }

    @Override public void onStopListening() { Probe.event(getClass().getSimpleName() + " stopped"); }
    @Override public void onClick() { Probe.event(getClass().getSimpleName() + " click"); }
    @Override public void onDestroy() {
        Probe.event(getClass().getSimpleName() + " destroy");
        super.onDestroy();
    }
}
