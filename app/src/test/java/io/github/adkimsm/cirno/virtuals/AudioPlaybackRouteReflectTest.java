package io.github.adkimsm.cirno.virtuals;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;

public class AudioPlaybackRouteReflectTest {
    @Test
    public void classifiesSingleValuesAndArrays() {
        assertEquals(AudioPlaybackConfigurationReflect.RouteState.POSITIVE,
                AudioPlaybackConfigurationReflect.classifyDeviceIds(7));
        assertEquals(AudioPlaybackConfigurationReflect.RouteState.EMPTY,
                AudioPlaybackConfigurationReflect.classifyDeviceIds(0));
        assertEquals(AudioPlaybackConfigurationReflect.RouteState.EMPTY,
                AudioPlaybackConfigurationReflect.classifyDeviceIds(-1));
        assertEquals(AudioPlaybackConfigurationReflect.RouteState.POSITIVE,
                AudioPlaybackConfigurationReflect.classifyDeviceIds(new int[]{0, 7}));
        assertEquals(AudioPlaybackConfigurationReflect.RouteState.EMPTY,
                AudioPlaybackConfigurationReflect.classifyDeviceIds(new int[0]));
        assertEquals(AudioPlaybackConfigurationReflect.RouteState.UNKNOWN,
                AudioPlaybackConfigurationReflect.classifyDeviceIds(null));
        assertEquals(AudioPlaybackConfigurationReflect.RouteState.UNKNOWN,
                AudioPlaybackConfigurationReflect.classifyDeviceIds("7"));
    }

    public static final class SinglePositive {
        int mDeviceId = 7;
    }

    public static final class SingleZero {
        int mDeviceId = 0;
    }

    public static final class ArrayMixed {
        int[] mDeviceIds = {0, 7};
    }

    public static final class ArrayNull {
        int[] mDeviceIds;
    }

    public static final class MissingField {
        Object getAudioDeviceInfos() {
            return List.of();
        }
    }

    public static final class MissingFieldNoDevice {
        Object getAudioDeviceInfo() {
            return null;
        }
    }

    public static final class MissingFieldDevice {
        Object getAudioDeviceInfo() {
            return "device";
        }
    }

    public static final class ThrowingField {
        Object getAudioDeviceInfos() {
            throw new IllegalStateException("denied");
        }
    }

    public static final class PositiveNoActualDevice {
        int mDeviceId = 7;
        Object getAudioDeviceInfos() {
            return List.of();
        }
    }

    public static final class PositiveWithDevice {
        int mDeviceId = 7;
        Object getAudioDeviceInfos() {
            return List.of("device");
        }
    }

    public static final class ArrayPositiveNoDeviceApi {
        int[] mDeviceIds = {0, 7};
    }

    public static final class EmptyArrayNoDeviceApi {
        int[] mDeviceIds = new int[0];
    }

    @Test
    public void positiveIdsStillUseDeviceResolutionWhenAvailable() {
        assertEquals(AudioPlaybackConfigurationReflect.RouteState.EMPTY,
                AudioPlaybackConfigurationReflect.readRouteState(new PositiveNoActualDevice()));
        assertEquals(AudioPlaybackConfigurationReflect.RouteState.POSITIVE,
                AudioPlaybackConfigurationReflect.readRouteState(new PositiveWithDevice()));
        assertEquals(AudioPlaybackConfigurationReflect.RouteState.UNKNOWN,
                AudioPlaybackConfigurationReflect.readRouteState(new SinglePositive()));
        assertEquals(AudioPlaybackConfigurationReflect.RouteState.UNKNOWN,
                AudioPlaybackConfigurationReflect.readRouteState(new ArrayPositiveNoDeviceApi()));
        assertEquals(AudioPlaybackConfigurationReflect.RouteState.EMPTY,
                AudioPlaybackConfigurationReflect.readRouteState(new SingleZero()));
        assertEquals(AudioPlaybackConfigurationReflect.RouteState.EMPTY,
                AudioPlaybackConfigurationReflect.readRouteState(new EmptyArrayNoDeviceApi()));
        assertEquals(AudioPlaybackConfigurationReflect.RouteState.UNKNOWN,
                AudioPlaybackConfigurationReflect.readRouteState(new ArrayMixed()));
    }

    @Test
    public void missingFieldsFallBackToDeviceApisAndUnreadableIsUnknown() {
        assertEquals(AudioPlaybackConfigurationReflect.RouteState.EMPTY,
                AudioPlaybackConfigurationReflect.readRouteState(new MissingField()));
        assertEquals(AudioPlaybackConfigurationReflect.RouteState.EMPTY,
                AudioPlaybackConfigurationReflect.readRouteState(new MissingFieldNoDevice()));
        assertEquals(AudioPlaybackConfigurationReflect.RouteState.POSITIVE,
                AudioPlaybackConfigurationReflect.readRouteState(new MissingFieldDevice()));
        assertEquals(AudioPlaybackConfigurationReflect.RouteState.UNKNOWN,
                AudioPlaybackConfigurationReflect.readRouteState(new ThrowingField()));
        assertEquals(AudioPlaybackConfigurationReflect.RouteState.UNKNOWN,
                AudioPlaybackConfigurationReflect.readRouteState(new ArrayNull()));
    }
}
