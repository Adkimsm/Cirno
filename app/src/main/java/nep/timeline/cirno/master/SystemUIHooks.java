package nep.timeline.cirno.master;

import nep.timeline.cirno.BuildConfig;
import nep.timeline.cirno.hooks.systemui.NotificationInteractionHook;
import nep.timeline.cirno.hooks.systemui.tile.TileClickHook;

public class SystemUIHooks {
    private static NotificationInteractionHook notifications;

    public static void start(ClassLoader classLoader) {
        new TileClickHook(classLoader).install();
        if (BuildConfig.DEBUG) {
            notifications = new NotificationInteractionHook(classLoader);
            notifications.install();
        }
    }

    public static void stopForHotReload() {
        if (notifications != null) {
            notifications.unhook();
            notifications = null;
        }
    }
}
