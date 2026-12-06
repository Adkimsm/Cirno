package nep.timeline.cirno.binder;

import android.app.ActivityOptions;
import android.os.Bundle;

import nep.timeline.cirno.reflect.CakeReflection;

/** Wire names shared by the Provider, hook side endpoint and interaction hosts. */
public final class InteractionProtocol {
    public static final String BINDER_KEY = "interaction_service";
    public static final String PUBLICATION_EPOCH = "interaction_publication_epoch";
    public static final String GET_METHOD = "get_interaction_service";
    public static final int VERSION = 1;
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
    public static final String SEND_MARKER = "nep.timeline.cirno.interaction_operation";

    public static int launchFlags(Bundle options) {
        if (options == null) return 0;
        Object parsed = CakeReflection.callStaticMethod(ActivityOptions.class, "fromBundle",
                new Class<?>[]{Bundle.class}, options);
        return parsed == null ? 0 : (int) CakeReflection.callMethod(parsed, "getPendingIntentLaunchFlags");
    }

    private InteractionProtocol() {}
}
