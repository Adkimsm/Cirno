package nep.timeline.cirno.master;

import nep.timeline.cirno.BuildConfig;
import nep.timeline.cirno.hooks.systemui.NotificationInteractionHook;
import nep.timeline.cirno.hooks.systemui.tile.TileClickHook;

public class SystemUIHooks {
    private static NotificationInteractionHook notifications;
    private static TileClickHook tiles;

    public static void start(ClassLoader classLoader) {
        tiles = new TileClickHook(classLoader);
        tiles.install();
        if (BuildConfig.DEBUG) {
            notifications = new NotificationInteractionHook(classLoader);
            notifications.install();
        }
    }

    public static void stopForHotReload() {
        if (tiles != null) {
            tiles.unhook();
            tiles = null;
        }
        if (notifications != null) {
            notifications.unhook();
            notifications = null;
        }
    }
}
