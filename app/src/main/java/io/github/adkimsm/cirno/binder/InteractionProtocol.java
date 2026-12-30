package io.github.adkimsm.cirno.binder;

import android.app.ActivityOptions;
import android.os.Bundle;
import android.os.IBinder;
import android.os.Parcel;
import android.os.RemoteException;

import io.github.adkimsm.cirno.reflect.CakeReflection;

/** Wire names shared by the Provider, hook side endpoint and interaction hosts. */
public final class InteractionProtocol {
    public static final String BINDER_KEY = "interaction_service";
    public static final String PUBLICATION_EPOCH = "interaction_publication_epoch";
    public static final String GET_METHOD = "get_interaction_service";
    public static final int VERSION = 7;
    public static final String STATUS = "status";
    public static final String SESSION = "session";
    public static final String SERVER_EPOCH = "server_epoch";
    public static final String PROTOCOL_VERSION = "protocol_version";
    public static final String CAPABILITIES = "capabilities";
    public static final int READY = 0;
    public static final int NOT_READY = 1;
    public static final int INVALID = 2;
    public static final int TIMEOUT = 3;
    public static final int CAPACITY = 4;
    public static final int NOTIFICATION_BODY = 1;
    public static final int NOTIFICATION_ACTION = 2;
    public static final int NOTIFICATION_REMOTE_VIEW = 4;
    public static final int NOTIFICATION_REPLY = 8;
    public static final int TILE_BIND_ATTEMPT = 32;
    public static final int TILE_CLICK = 64;
    public static final int TILE_ON_CLICK = 128;
    public static final int TILE_CANDIDATE = 256;
    public static final int TILE_ACTIVITY = 512;
    public static final int SYSTEM_UI_SOURCES = NOTIFICATION_BODY | NOTIFICATION_ACTION
            | NOTIFICATION_REMOTE_VIEW | NOTIFICATION_REPLY | TILE_BIND_ATTEMPT | TILE_CLICK
            | TILE_ON_CLICK | TILE_CANDIDATE | TILE_ACTIVITY;
    public static final String TILE_DIALOG = "tile_dialog";
    public static final String TILE_MANAGER = "tile_manager";
    // AOSP TileService.EXTRA_TOKEN (hidden on SDK 31–36). This is not a Cirno marker.
    public static final String PLATFORM_TILE_TOKEN = "token";
    public static final String TILE_NONCE = "tile_nonce";
    public static final String TILE_CANDIDATE_MARKER = "io.github.adkimsm.cirno.tile_candidate";
    public static final String TILE_OPERATION_MARKER = "io.github.adkimsm.cirno.tile_operation";
    public static final String TILE_NULL_OPTIONS = "io.github.adkimsm.cirno.tile_null_options";
    public static final String TILE_COMPONENT = "tile_component";
    public static final String TILE_ATTEMPT = "tile_attempt";
    public static final String TILE_ATTEMPT_MARKER = "io.github.adkimsm.cirno.tile_attempt";
    public static final String ATTEMPT_RESULT = "attempt_result";
    public static final int ATTEMPT_UNKNOWN = 0;
    public static final int ATTEMPT_BLOCKED = 1;
    public static final int ATTEMPT_PLATFORM_ACCEPTED = 2;
    public static final int ATTEMPT_PLATFORM_FAILED = 3;
    public static final String WORK_CHALLENGE = "work_challenge";

    /** Replies use AMS, including when their PendingIntent happens to target an Activity. */
    public static boolean usesActivitySender(int source) {
        return source == NOTIFICATION_ACTION || source == NOTIFICATION_REMOTE_VIEW;
    }
    public static final String SOURCE = "source";
    public static final String NOTIFICATION_KEY = "notification_key";
    public static final String ACTION_INDEX = "action_index";
    public static final String POST_TIME = "post_time";
    public static final String USER_ID = "user_id";
    public static final String PENDING_INTENT = "pending_intent";
    public static final String FILL_IN = "fill_in";
    public static final String RESOLVED_TYPE = "resolved_type";
    public static final String LAUNCH_FLAGS = "launch_flags";
    public static final String OPERATION = "operation";
    public static final String EXPIRES_AT = "expires_at";
    public static final String TARGET_PACKAGE = "target_package";
    public static final String TARGET_CLASS = "target_class";
    public static final String TARGET_PACKAGES = "target_packages";
    public static final String TARGET_CLASSES = "target_classes";
    public static final String TARGET_UIDS = "target_uids";
    public static final String TARGET_USERS = "target_users";
    public static final String SEND_MARKER = "io.github.adkimsm.cirno.interaction_operation";
    public static final String NULL_SEND_OPTIONS = "io.github.adkimsm.cirno.interaction_null_options";

    public static int launchFlags(Bundle options) {
        if (options == null) return 0;
        Object parsed = CakeReflection.callStaticMethod(ActivityOptions.class, "fromBundle",
                new Class<?>[]{Bundle.class}, options);
        return parsed == null ? 0 : (int) CakeReflection.callMethod(parsed, "getPendingIntentLaunchFlags");
    }

    public static boolean reportHookAudit(IHookInteractionService api, IBinder session,
                                          String auditJsonl, boolean append) throws RemoteException {
        if (api == null || session == null || auditJsonl == null || auditJsonl.isEmpty()) return false;
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(IHookInteractionService.DESCRIPTOR);
            data.writeStrongBinder(session);
            data.writeString(auditJsonl);
            data.writeInt(append ? 1 : 0);
            // Check transact() explicitly so an older system_server ignores the new method safely.
            boolean implemented = api.asBinder().transact(
                    IHookInteractionService.Stub.TRANSACTION_reportHookAudit, data, reply, 0);
            if (!implemented) return false;
            reply.readException();
            return true;
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    private InteractionProtocol() {}
}
