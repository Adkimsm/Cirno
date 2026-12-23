package io.github.adkimsm.cirno.binder;

import android.app.PendingIntent;
import android.content.Intent;

import java.util.Objects;
import java.util.IdentityHashMap;

/** Only routing data crosses the interaction channel; extras, reply data and grants stay platform-owned. */
public final class NotificationIntents {
    private NotificationIntents() {}

    public static Intent routingCopy(Intent intent) {
        return routingCopy(intent, new IdentityHashMap<>());
    }

    private static Intent routingCopy(Intent intent, IdentityHashMap<Intent, Boolean> seen) {
        if (intent == null) return null;
        if (seen.size() >= InteractionOperations.MAX_STEPS || seen.put(intent, Boolean.TRUE) != null)
            throw new IllegalArgumentException("Unsupported notification selector chain");
        Intent copy = new Intent().setAction(intent.getAction()).setDataAndType(intent.getData(), intent.getType())
                .setIdentifier(intent.getIdentifier()).setPackage(intent.getPackage()).setComponent(intent.getComponent())
                .setFlags(intent.getFlags());
        if (intent.getCategories() != null) for (String category : intent.getCategories()) copy.addCategory(category);
        if (intent.getSelector() != null) copy.setSelector(routingCopy(intent.getSelector(), seen));
        return copy;
    }

    static boolean sameRouting(Intent expected, Intent actual) {
        if (expected == null || actual == null) return expected == actual;
        return expected.getFlags() == actual.getFlags() && expected.filterEquals(actual)
                && sameRouting(expected.getSelector(), actual.getSelector());
    }

    public static boolean sameResolvedFilter(Intent expected, Intent actual) {
        return expected != null && actual != null && expected.filterEquals(actual)
                && sameRouting(expected.getSelector(), actual.getSelector());
    }

    record Delivery(Intent[] intents, String[] types) {}

    static Delivery merge(Intent[] stack, String[] types, int flags, Intent fillIn, String fillType, int launchFlags) {
        if (stack == null || stack.length == 0 || stack.length > InteractionOperations.MAX_STEPS
                || (types != null && types.length != stack.length)) return null;
        Intent[] copies = new Intent[stack.length];
        String[] resolvedTypes = types == null ? new String[stack.length] : types.clone();
        for (int i = 0; i < stack.length; i++) {
            if (stack[i] == null) return null; // Do not guess the platform's filtered stack indices.
            copies[i] = routingCopy(stack[i]);
        }
        int last = copies.length - 1;
        if ((flags & PendingIntent.FLAG_IMMUTABLE) == 0 && fillIn != null
                && (copies[last].fillIn(fillIn, flags) & Intent.FILL_IN_DATA) != 0) {
            resolvedTypes[last] = fillType;
        }
        copies[last].addFlags(launchFlags);
        return new Delivery(copies, resolvedTypes);
    }

    static boolean matchesSend(Intent expected, String expectedType, int expectedFlags,
            Intent actual, String actualType, int actualFlags) {
        return expectedFlags == actualFlags && Objects.equals(expectedType, actualType) && sameRouting(expected, actual);
    }
}
