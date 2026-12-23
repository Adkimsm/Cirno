package io.github.adkimsm.cirno.handlers;

import java.util.Set;

import io.github.adkimsm.cirno.entity.AppRecord;
import io.github.adkimsm.cirno.services.AudioPlaybackEvidence;

public class AudioHandler {
    public static final int PLAYER_STATE_RELEASED = 0;
    public static final int PLAYER_STATE_IDLE = 1;
    public static final int PLAYER_STATE_STARTED = 2;
    public static final int PLAYER_STATE_PAUSED = 3;
    public static final int PLAYER_STATE_STOPPED = 4;
    public static final int PLAYER_UPDATE_DEVICE_ID = 5;
    public static final int PLAYER_UPDATE_PORT_ID = 6;
    public static final Set<Integer> LISTEN_EVENT = Set.of(
            PLAYER_STATE_RELEASED, PLAYER_STATE_IDLE, PLAYER_STATE_STARTED,
            PLAYER_STATE_PAUSED, PLAYER_STATE_STOPPED,
            PLAYER_UPDATE_DEVICE_ID, PLAYER_UPDATE_PORT_ID
    );

    public static void call(AppRecord appRecord, int event, int interfaceId) {
        AudioPlaybackEvidence.onPlayerEvent(appRecord, event, interfaceId);
    }
}
