package nep.timeline.cirno.master;

import nep.timeline.cirno.BuildConfig;
import nep.timeline.cirno.hooks.systemui.NotificationInteractionHook;
import nep.timeline.cirno.hooks.systemui.tile.TileClickHook;

public class SystemUIHooks {
    private static NotificationInteractionHook notifications;
    private static TileClickHook tiles;
    private static nep.timeline.cirno.hooks.systemui.tile.TileInteractionHook tileInteractions;

    public static void start(ClassLoader classLoader) {
        nep.timeline.cirno.hooks.systemui.SystemUiInteractionClient.start();
        if (!BuildConfig.DEBUG || android.os.Build.VERSION.SDK_INT < 31 || android.os.Build.VERSION.SDK_INT > 36) {
            tiles = new TileClickHook(classLoader);
            tiles.install();
        }
        if (BuildConfig.DEBUG) {
            notifications = new NotificationInteractionHook(classLoader);
            notifications.install();
            tileInteractions = new nep.timeline.cirno.hooks.systemui.tile.TileInteractionHook(classLoader);
            tileInteractions.install();
        }
    }

    public static void stopForHotReload() {
        nep.timeline.cirno.hooks.systemui.SystemUiInteractionClient.stop();
        if (tileInteractions != null) {
            tileInteractions.unhook();
            tileInteractions = null;
        }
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
