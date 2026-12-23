package io.github.adkimsm.cirno.hooks.systemui.tile;

import org.junit.Test;

import static org.junit.Assert.*;

public class TileActivityStarterSelectionTest {
    private static final String PHONE = "com.android.systemui.statusbar.phone.";

    @Test public void olderVersionsDoNotReadUnavailableSceneFlag() {
        assertEquals(PHONE + "ActivityStarterImpl$ActivityStarterInternal",
                TileInteractionHook.activityStarterClass(34, () -> { throw new AssertionError(); }));
        assertEquals(PHONE + "LegacyActivityStarterInternalImpl",
                TileInteractionHook.activityStarterClass(35, () -> { throw new AssertionError(); }));
    }

    @Test public void androidSixteenRequiresOnlyPlatformSelectedImplementation() {
        assertEquals(PHONE + "LegacyActivityStarterInternalImpl",
                TileInteractionHook.activityStarterClass(36, () -> false));
        assertEquals(PHONE + "ActivityStarterInternalImpl",
                TileInteractionHook.activityStarterClass(36, () -> true));
    }

    @Test public void androidSeventeenAttemptsTheSameSceneSelectedImplementation() {
        assertEquals(PHONE + "LegacyActivityStarterInternalImpl",
                TileInteractionHook.activityStarterClass(37, () -> false));
        assertEquals(PHONE + "ActivityStarterInternalImpl",
                TileInteractionHook.activityStarterClass(37, () -> true));
    }

    @Test public void futureVersionsAttemptTheLatestSceneSelectedImplementation() {
        assertEquals(PHONE + "LegacyActivityStarterInternalImpl",
                TileInteractionHook.activityStarterClass(38, () -> false));
        assertEquals(PHONE + "ActivityStarterInternalImpl",
                TileInteractionHook.activityStarterClass(38, () -> true));
    }

    @Test public void unknownSceneFlagCannotGuessACompatibleImplementation() {
        var failure = new IllegalStateException("unreadable flag");
        assertSame(failure, assertThrows(IllegalStateException.class,
                () -> TileInteractionHook.activityStarterClass(36, () -> { throw failure; })));
        assertThrows(IllegalArgumentException.class,
                () -> TileInteractionHook.activityStarterClass(33, () -> false));
    }
}
