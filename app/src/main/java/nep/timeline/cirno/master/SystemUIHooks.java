package nep.timeline.cirno.master;

import nep.timeline.cirno.hooks.systemui.NotificationInteractionHook;

public class SystemUIHooks {
    private static NotificationInteractionHook notifications;
    private static nep.timeline.cirno.hooks.systemui.tile.TileInteractionHook tileInteractions;

    public static void start(ClassLoader classLoader) {
        if (android.os.Build.VERSION.SDK_INT < 31 || android.os.Build.VERSION.SDK_INT > 36) return;
        nep.timeline.cirno.hooks.systemui.SystemUiInteractionClient.start();
        notifications = new NotificationInteractionHook(classLoader);
        notifications.install();
        tileInteractions = new nep.timeline.cirno.hooks.systemui.tile.TileInteractionHook(classLoader);
        tileInteractions.install();
        int sources = notifications.isOperational()
                ? nep.timeline.cirno.binder.InteractionProtocol.NOTIFICATION_BODY
                        | nep.timeline.cirno.binder.InteractionProtocol.NOTIFICATION_ACTION
                        | nep.timeline.cirno.binder.InteractionProtocol.NOTIFICATION_REMOTE_VIEW
                        | nep.timeline.cirno.binder.InteractionProtocol.NOTIFICATION_REPLY : 0;
        if (tileInteractions.isOperational()) sources |= nep.timeline.cirno.binder.InteractionProtocol.TILE_BIND_ATTEMPT
                | nep.timeline.cirno.binder.InteractionProtocol.TILE_CLICK
                | nep.timeline.cirno.binder.InteractionProtocol.TILE_ON_CLICK
                | nep.timeline.cirno.binder.InteractionProtocol.TILE_CANDIDATE
                | nep.timeline.cirno.binder.InteractionProtocol.TILE_ACTIVITY;
        nep.timeline.cirno.hooks.systemui.SystemUiInteractionClient.setInstalledSources(sources);
        nep.timeline.cirno.hooks.systemui.SystemUiInteractionClient.prime();
    }

    public static void stopForHotReload() {
        nep.timeline.cirno.hooks.systemui.SystemUiInteractionClient.stop();
        if (tileInteractions != null) {
            tileInteractions.unhook();
            tileInteractions = null;
        }
        if (notifications != null) {
            notifications.unhook();
            notifications = null;
        }
    }
}
