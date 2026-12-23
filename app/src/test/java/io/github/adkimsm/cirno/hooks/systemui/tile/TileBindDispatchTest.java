package io.github.adkimsm.cirno.hooks.systemui.tile;

import static org.junit.Assert.*;
import org.junit.Test;

public class TileBindDispatchTest {
    private final TileBindDispatch dispatch = new TileBindDispatch();

    @Test public void ticketIsSingleUseAndManagerSpecific() {
        Object manager = new Object(), ticket = dispatch.enqueue(manager);
        assertFalse(dispatch.take(new Object(), ticket));
        assertFalse(dispatch.take(manager, new Object()));
        assertTrue(dispatch.take(manager, ticket));
        assertFalse(dispatch.take(manager, ticket));
    }

    @Test public void newerRequestSupersedesQueuedRequestWithoutConsumingNewTicket() {
        Object manager = new Object(), old = dispatch.enqueue(manager), next = dispatch.enqueue(manager);
        assertFalse(dispatch.take(manager, old));
        assertTrue(dispatch.take(manager, next));
    }

    @Test public void unbindDeathAndReloadCancelQueuedWork() {
        Object manager = new Object(), ticket = dispatch.enqueue(manager);
        dispatch.remove(manager);
        assertFalse(dispatch.take(manager, ticket));
        ticket = dispatch.enqueue(manager);
        dispatch.clear();
        assertFalse(dispatch.take(manager, ticket));
        assertFalse(dispatch.take(manager, null));
    }

    @Test public void boundedQueueDoesNotEvictOrInventWork() {
        Object manager = new Object(), ticket = dispatch.enqueue(manager);
        for (int i = 1; i < TileBindDispatch.CAPACITY; i++) assertNotNull(dispatch.enqueue(new Object()));
        assertNull(dispatch.enqueue(new Object()));
        assertTrue(dispatch.take(manager, ticket));
        assertNotNull(dispatch.enqueue(new Object()));
        assertNull(dispatch.enqueue(null));
    }

    @Test public void reloadDrainsExactTicketsWithoutAffectingNewWork() {
        Object manager = new Object(), ticket = dispatch.enqueue(manager);
        var old = dispatch.drain();
        assertSame(ticket, old.get(manager));
        Object next = dispatch.enqueue(manager);
        assertFalse(dispatch.take(manager, ticket));
        assertTrue(dispatch.take(manager, next));
        assertTrue(dispatch.drain().isEmpty());
    }

    @Test public void unavailableOwnerAndMissingComponentNeverBecomeClickable() {
        assertFalse(TileInteractionHook.pendingClickAllowed(0, 0, true, true));
        assertFalse(TileInteractionHook.pendingClickAllowed(0, 1, false, true));
        assertFalse(TileInteractionHook.pendingClickAllowed(0, 1, true, false));
        assertFalse(TileInteractionHook.pendingClickAllowed(0, -1, true, true));
    }

    @Test public void onlyPendingPresentationOfAnAvailableOwnerEnablesOriginalListener() {
        assertTrue(TileInteractionHook.pendingClickAllowed(0, 1, true, true));
        assertTrue(TileInteractionHook.pendingClickAllowed(0, 2, true, true));
        assertFalse(TileInteractionHook.pendingClickAllowed(1, 1, true, true));
        assertFalse(TileInteractionHook.pendingClickAllowed(2, 2, true, true));
    }
}
