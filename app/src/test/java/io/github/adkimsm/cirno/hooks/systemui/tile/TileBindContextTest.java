package io.github.adkimsm.cirno.hooks.systemui.tile;

import static org.junit.Assert.*;

import org.junit.Test;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

public class TileBindContextTest {
    @Test public void nestedUnknownCallCannotBorrowOuterManagerAndScopeIsRestored() {
        var outer = new TileBindContext.Binding(new Object(), null, 0);
        var previous = TileBindContext.replace(outer);
        try {
            assertSame(outer, TileBindContext.current());
            var saved = TileBindContext.replace(null);
            try { assertNull(TileBindContext.current()); }
            finally { TileBindContext.replace(saved); }
            assertSame(outer, TileBindContext.current());
        } finally { TileBindContext.replace(previous); }
        assertNull(TileBindContext.current());
    }

    @Test public void bindingScopeDoesNotCrossThreads() throws Exception {
        var previous = TileBindContext.replace(new TileBindContext.Binding(new Object(), null, 0));
        try {
            var task = new FutureTask<>(TileBindContext::current);
            new Thread(task).start();
            assertNull(task.get(5, TimeUnit.SECONDS));
            assertNotNull(TileBindContext.current());
        } finally { TileBindContext.replace(previous); }
    }
}
