package io.github.adkimsm.cirno.services;

import org.junit.Test;
import static org.junit.Assert.*;

public class SystemActivityContinuationTest {
    @Test public void senderAndPageUseIdentityAndOnlyOneTakeCanSucceed() {
        var table = new SystemActivityContinuation<String>();
        Object sender = new String("sender"), page = new String("page");
        assertTrue(table.put(sender, page, "target", 1, 0));
        assertNull(table.take(new String("sender"), 1, 1, value -> true));
        assertNull(table.take(sender, 1, 1, value -> value == new String("page")));
        assertEquals("target", table.take(sender, 1, 1, value -> value == page));
        assertNull(table.take(sender, 1, 1, value -> true));
    }

    @Test public void deadlineReloadFailureAndPageRemovalInvalidateContinuations() {
        var table = new SystemActivityContinuation<String>();
        Object first = new Object(), second = new Object(), page = new Object();
        table.put(first, page, "first", 1, 10);
        table.put(second, page, "second", 1, 10);
        table.removePage(page);
        assertNull(table.take(first, 1, 11, value -> true));
        assertNull(table.take(second, 1, 11, value -> true));
        table.put(first, page, "first", 1, 10);
        assertNull(table.take(first, 2, 11, value -> true));
        table.put(first, page, "first", 2, 10);
        assertNull(table.take(first, 2, 120_010, value -> true));
    }

    @Test public void capacityAndDuplicateRegistrationDoNotRenewOrEvict() {
        var table = new SystemActivityContinuation<String>();
        Object first = new Object(), page = new Object();
        assertTrue(table.put(first, page, "first", 1, 0));
        assertFalse(table.put(first, page, "replacement", 1, 100));
        for (int i = 1; i < 256; i++) assertTrue(table.put(new Object(), page, "other", 1, 0));
        assertFalse(table.put(new Object(), page, "overflow", 1, 0));
        assertEquals("first", table.take(first, 1, 1, value -> value == page));
        table.clear();
        assertTrue(table.put(first, page, "new", 1, 1));
    }

    @Test public void lookupDoesNotConsumeOrRenewTheOriginalDeadline() {
        var table = new SystemActivityContinuation<String>();
        Object sender = new Object(), page = new Object();
        table.put(sender, page, "target", 1, 0);
        assertTrue(table.contains(sender, 1, 1));
        assertTrue(table.containsPage(page, 1, 1));
        assertFalse(table.containsPage(new Object(), 1, 1));
        assertEquals("target", table.peek(sender, 1, 119_999, value -> value == page));
        assertNull(table.peek(sender, 1, 119_999, value -> false));
        assertNull(table.take(sender, 1, 120_000, value -> true));
        assertFalse(table.containsPage(page, 1, 120_000));
    }
}
