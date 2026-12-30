package io.github.adkimsm.cirno.master;

import io.github.adkimsm.cirno.framework.HookAuditStore;
import io.github.adkimsm.cirno.hooks.systemui.NotificationInteractionHook;

public class SystemUIHooks {
    private static NotificationInteractionHook notifications;
    private static io.github.adkimsm.cirno.hooks.systemui.tile.TileInteractionHook tileInteractions;

    public static void start(ClassLoader classLoader) {
        if (android.os.Build.VERSION.SDK_INT < 31) return;
        HookAuditStore.beginSystemUiSession();
        io.github.adkimsm.cirno.hooks.systemui.SystemUiInteractionClient.start();
        notifications = new NotificationInteractionHook(classLoader);
        notifications.install();
        tileInteractions = new io.github.adkimsm.cirno.hooks.systemui.tile.TileInteractionHook(classLoader);
        tileInteractions.install();
        int sources = notifications.isOperational()
                ? io.github.adkimsm.cirno.binder.InteractionProtocol.NOTIFICATION_BODY
                        | io.github.adkimsm.cirno.binder.InteractionProtocol.NOTIFICATION_ACTION
                        | io.github.adkimsm.cirno.binder.InteractionProtocol.NOTIFICATION_REMOTE_VIEW
                        | io.github.adkimsm.cirno.binder.InteractionProtocol.NOTIFICATION_REPLY : 0;
        sources |= tileInteractions.installedSources();
        io.github.adkimsm.cirno.hooks.systemui.SystemUiInteractionClient.setInstalledSources(sources);
        io.github.adkimsm.cirno.hooks.systemui.SystemUiInteractionClient.prime();
    }

    public static void stopForHotReload() {
        io.github.adkimsm.cirno.hooks.systemui.SystemUiInteractionClient.stop();
        if (tileInteractions != null) {
            tileInteractions.unhook();
            tileInteractions = null;
        }
        if (notifications != null) {
            notifications.unhook();
            notifications = null;
        }
        HookAuditStore.stopSession();
    }
}
