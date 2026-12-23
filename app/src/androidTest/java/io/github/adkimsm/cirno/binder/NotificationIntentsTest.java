package io.github.adkimsm.cirno.binder;

import android.app.PendingIntent;
import android.content.ClipData;
import android.content.ComponentName;
import android.content.Intent;
import android.net.Uri;

import androidx.test.ext.junit.runners.AndroidJUnit4;

import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.*;

/** Runs against Android Intent itself, not JVM android.jar stubs or a reimplemented fillIn. */
@RunWith(AndroidJUnit4.class)
public class NotificationIntentsTest {
    private static Intent activity(String name) {
        return new Intent("example.OPEN").setComponent(new ComponentName("example.app", name));
    }

    @Test public void routingCopyStripsPayloadWithoutChangingOriginalOrSelector() {
        Intent selector = activity("Selected").putExtra("private", "selector payload");
        Intent original = new Intent("example.OUTER").setFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                .putExtra("private", "reply payload");
        original.setClipData(ClipData.newPlainText("label", "private"));
        original.setSelector(selector);
        Intent copy = NotificationIntents.routingCopy(original);
        assertNotSame(original, copy);
        assertNull(copy.getExtras());
        assertNull(copy.getClipData());
        assertNotSame(selector, copy.getSelector());
        assertNull(copy.getSelector().getExtras());
        assertTrue(NotificationIntents.sameRouting(original, copy));
        copy.getSelector().setComponent(new ComponentName("other.app", "Other"));
        assertEquals("Selected", selector.getComponent().getClassName());
        assertEquals("reply payload", original.getStringExtra("private"));
        assertNotNull(original.getClipData());
    }

    @Test public void mutableFillInChangesOnlyLastIntentAndResolvedTypeWhenDataChanges() {
        Intent first = activity("First");
        Intent last = activity("Last");
        Intent fill = new Intent().setDataAndType(Uri.parse("content://example/item"), "text/plain");
        var merged = NotificationIntents.merge(new Intent[]{first, last}, new String[]{"first/type", null},
                PendingIntent.FLAG_MUTABLE, fill, "text/plain", Intent.FLAG_ACTIVITY_NEW_TASK);
        assertNotNull(merged);
        assertNull(merged.intents()[0].getData());
        assertEquals("first/type", merged.types()[0]);
        assertEquals(fill.getData(), merged.intents()[1].getData());
        assertEquals("text/plain", merged.types()[1]);
        assertEquals(Intent.FLAG_ACTIVITY_NEW_TASK, merged.intents()[1].getFlags());
        assertEquals(0, last.getFlags());
        assertNull(last.getData());
    }

    @Test public void immutableIgnoresFillInButStillAcceptsPlatformLaunchFlags() {
        Intent base = activity("Original").setType("original/type");
        var merged = NotificationIntents.merge(new Intent[]{base}, new String[]{"original/type"},
                PendingIntent.FLAG_IMMUTABLE | Intent.FILL_IN_COMPONENT | Intent.FILL_IN_DATA,
                activity("Other").setType("other/type"), "other/type", Intent.FLAG_ACTIVITY_NEW_TASK);
        assertNotNull(merged);
        assertEquals(base.getComponent(), merged.intents()[0].getComponent());
        assertEquals("original/type", merged.types()[0]);
        assertEquals(Intent.FLAG_ACTIVITY_NEW_TASK, merged.intents()[0].getFlags());
    }

    @Test public void mutableDoesNotChangeComponentWithoutExplicitFillInPermission() {
        var merged = NotificationIntents.merge(new Intent[]{activity("Original")}, null,
                PendingIntent.FLAG_MUTABLE, activity("Other"), null, 0);
        assertNotNull(merged);
        assertEquals("Original", merged.intents()[0].getComponent().getClassName());
        var replaced = NotificationIntents.merge(new Intent[]{activity("Original")}, null,
                PendingIntent.FLAG_MUTABLE | Intent.FILL_IN_COMPONENT, activity("Other"), null, 0);
        assertEquals("Other", replaced.intents()[0].getComponent().getClassName());
    }

    @Test public void selectorFillInRequiresExplicitPermissionAndIsCopied() {
        Intent fill = new Intent("example.OUTER");
        fill.setSelector(activity("Selected"));
        var noPermission = NotificationIntents.merge(new Intent[]{new Intent("example.OUTER")}, null,
                PendingIntent.FLAG_MUTABLE, fill, null, 0);
        assertNull(noPermission.intents()[0].getSelector());
        var allowed = NotificationIntents.merge(new Intent[]{new Intent("example.OUTER")}, null,
                PendingIntent.FLAG_MUTABLE | Intent.FILL_IN_SELECTOR, fill, null, 0);
        assertNotSame(fill.getSelector(), allowed.intents()[0].getSelector());
        assertEquals("Selected", allowed.intents()[0].getSelector().getComponent().getClassName());
    }

    @Test public void unchangedDataKeepsCreatorsResolvedType() {
        Intent base = activity("Original").setDataAndType(Uri.parse("content://example/base"), "base/type");
        Intent fill = new Intent().setDataAndType(Uri.parse("content://example/fill"), "fill/type");
        var merged = NotificationIntents.merge(new Intent[]{base}, new String[]{"base/type"},
                PendingIntent.FLAG_MUTABLE, fill, "fill/type", 0);
        assertEquals("base/type", merged.types()[0]);
        assertEquals(base.getData(), merged.intents()[0].getData());
    }

    @Test public void sendMatchingIncludesSelectorFlagsAndResolvedType() {
        Intent expected = new Intent("example.OUTER");
        expected.setSelector(activity("Selected"));
        Intent actual = NotificationIntents.routingCopy(expected);
        assertTrue(NotificationIntents.matchesSend(expected, "type", 0, actual, "type", 0));
        actual.getSelector().setComponent(new ComponentName("other.app", "Other"));
        assertFalse(NotificationIntents.matchesSend(expected, "type", 0, actual, "type", 0));
        actual = NotificationIntents.routingCopy(expected).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        assertFalse(NotificationIntents.matchesSend(expected, "type", 0, actual, "type", 0));
        assertFalse(NotificationIntents.matchesSend(expected, "type", 0, expected, "different/type", 0));
        assertFalse(NotificationIntents.matchesSend(expected, "type", 0, expected, "type", 1));
    }

    @Test public void finalMatchingAllowsPlatformTaskFlagsButNotSelectorRedirection() {
        Intent expected = activity("Original");
        expected.setSelector(activity("Selected"));
        Intent actual = NotificationIntents.routingCopy(expected).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        assertTrue(NotificationIntents.sameResolvedFilter(expected, actual));
        actual.getSelector().setComponent(new ComponentName("other.app", "Other"));
        assertFalse(NotificationIntents.sameResolvedFilter(expected, actual));
    }

    @Test public void malformedAndOversizedStacksAreNotPartiallyPrepared() {
        assertNull(NotificationIntents.merge(null, null, 0, null, null, 0));
        assertNull(NotificationIntents.merge(new Intent[0], null, 0, null, null, 0));
        assertNull(NotificationIntents.merge(new Intent[]{activity("First"), null}, null, 0, null, null, 0));
        assertNull(NotificationIntents.merge(new Intent[]{activity("First")}, new String[0], 0, null, null, 0));
        assertNull(NotificationIntents.merge(new Intent[33], null, 0, null, null, 0));
    }

    @Test public void cyclicSelectorsAreRejectedBeforeRecursiveCopyCanOverflow() {
        Intent first = new Intent("example.FIRST");
        Intent second = new Intent("example.SECOND");
        first.setSelector(second);
        second.setSelector(first);
        assertThrows(IllegalArgumentException.class, () -> NotificationIntents.routingCopy(first));
    }
}
