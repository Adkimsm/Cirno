package nep.timeline.cirno.virtuals;

import android.media.AudioPlaybackConfiguration;

import nep.timeline.cirno.reflect.CakeReflection;

public class AudioPlaybackConfigurationReflect {
    private final AudioPlaybackConfiguration instance;

    public AudioPlaybackConfigurationReflect(AudioPlaybackConfiguration audioRecordingConfiguration) {
        this.instance = audioRecordingConfiguration;
    }

    public int getPlayerInterfaceId() {
        return (int) CakeReflection.callMethod(this.instance, "getPlayerInterfaceId");
    }

    public int getClientUid() {
        return (int) CakeReflection.callMethod(this.instance, "getClientUid");
    }

    public int getClientPid() {
        return (int) CakeReflection.callMethod(this.instance, "getClientPid");
    }

    public int getPlayerType() {
        return (int) CakeReflection.callMethod(this.instance, "getPlayerType");
    }

    public int getPlayerState() {
        return (int) CakeReflection.callMethod(this.instance, "getPlayerState");
    }

    public Boolean isActive() {
        Object value = CakeReflection.callMethod(this.instance, "isActive");
        return value instanceof Boolean ? (Boolean) value : null;
    }

    /** null means this platform exposes no reliable output-route evidence for this config. */
    public Boolean hasOutputRoute() {
        try {
            java.lang.reflect.Method method = CakeReflection.findMethodExactIfExists(
                    instance.getClass(), "getAudioDeviceInfos");
            if (method != null) {
                Object value = method.invoke(instance);
                if (value instanceof java.util.List<?> devices)
                    return !devices.isEmpty();
            }
        } catch (Throwable ignored) {
        }
        try {
            Object device = CakeReflection.callMethod(this.instance, "getAudioDeviceInfo");
            return device != null;
        } catch (Throwable ignored) {
            return null;
        }
    }
}
