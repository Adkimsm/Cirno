package nep.timeline.cirno.binder;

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

    private InteractionProtocol() {}
}
