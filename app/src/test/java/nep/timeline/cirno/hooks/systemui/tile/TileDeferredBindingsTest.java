package nep.timeline.cirno.hooks.systemui.tile;

import static org.junit.Assert.*;

import org.junit.Test;

import nep.timeline.cirno.binder.InteractionProtocol;

public class TileDeferredBindingsTest {
    private final TileDeferredBindings table = new TileDeferredBindings();
    private final Object manager = new Object(), session = new Object();
    private void block(long now) {
        table.record(manager, "app", "app.Tile", 0, session, InteractionProtocol.ATTEMPT_BLOCKED, now);
    }

    @Test public void onlyExplicitPolicyBlockCreatesDeferredBinding() {
        for (int result : new int[]{InteractionProtocol.ATTEMPT_UNKNOWN, InteractionProtocol.ATTEMPT_PLATFORM_FAILED,
                InteractionProtocol.ATTEMPT_PLATFORM_ACCEPTED}) {
            table.record(manager, "app", "app.Tile", 0, session, result, 100);
            assertNull(table.take(manager, "app", "app.Tile", 0, session, 100));
        }
        block(100);
        assertNotNull(table.take(manager, "app", "app.Tile", 0, session, 100));
        assertNull(table.take(manager, "app", "app.Tile", 0, session, 100));
    }

    @Test public void deferredBindingRequiresSameManagerTargetUserAndSession() {
        block(100);
        assertNull(table.take(new Object(), "app", "app.Tile", 0, session, 100));
        assertNotNull(table.take(manager, "app", "app.Tile", 0, session, 100));
        block(100);
        assertNull(table.take(manager, "other", "app.Tile", 0, session, 100));
        block(100);
        assertNull(table.take(manager, "app", "other.Tile", 0, session, 100));
        block(100);
        assertNull(table.take(manager, "app", "app.Tile", 1, session, 100));
        block(100);
        assertNull(table.take(manager, "app", "app.Tile", 0, new Object(), 100));
    }

    @Test public void repeatedBlockCannotExtendDeadlineAndLifecycleCleanupRevokes() {
        block(100);
        block(1_000);
        assertNull(table.take(manager, "app", "app.Tile", 0, session, 100 + TileDeferredBindings.TTL_MS));
        block(100);
        table.remove(manager);
        assertNull(table.take(manager, "app", "app.Tile", 0, session, 100));
        block(100);
        table.clear();
        assertNull(table.take(manager, "app", "app.Tile", 0, session, 100));
    }

    @Test public void capacityNeverEvictsAnEarlierBlockedManager() {
        block(100);
        for (int i = 1; i < TileDeferredBindings.CAPACITY; i++)
            table.record(new Object(), "app", "app.Tile", 0, session, InteractionProtocol.ATTEMPT_BLOCKED, 100);
        Object extra = new Object();
        table.record(extra, "app", "app.Tile", 0, session, InteractionProtocol.ATTEMPT_BLOCKED, 100);
        assertNull(table.take(extra, "app", "app.Tile", 0, session, 100));
        assertNotNull(table.take(manager, "app", "app.Tile", 0, session, 100));
    }

    @Test public void readingResultCannotExtendServerAttemptDeadline() {
        table.record(manager, "app", "app.Tile", 0, session, InteractionProtocol.ATTEMPT_BLOCKED, 200, 300);
        assertNull(table.take(manager, "app", "app.Tile", 0, session, 300));
        table.record(manager, "app", "app.Tile", 0, session, InteractionProtocol.ATTEMPT_BLOCKED, 300, 300);
        assertNull(table.take(manager, "app", "app.Tile", 0, session, 300));
    }
}
