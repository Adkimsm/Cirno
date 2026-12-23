package io.github.adkimsm.cirno.services;

import org.junit.Test;
import static org.junit.Assert.*;

public class MediaActivitySequenceTest {
    private static MediaActivitySequence.Target target(String name) {
        return new MediaActivitySequence.Target("pkg", name, 10001, 0, 1);
    }

    @Test public void completeResolvedListIsRequiredAndStepsMustFinishInOrder() {
        var steps = new MediaActivitySequence(2);
        Object first = new Object(), second = new Object(), request = new Object();
        assertTrue(steps.add(first, target("A")));
        assertTrue(steps.add(second, target("B")));
        assertTrue(steps.take(first, request, target("A")));
        assertTrue(steps.matches(request, target("A")));
        assertFalse(steps.matches(new Object(), target("A")));
        assertFalse(steps.matches(request, target("B")));
        steps.finish(request, true);
        Object next = new Object();
        assertTrue(steps.take(second, next, target("B")));
        steps.finish(next, true);
        assertFalse(steps.take(second, new Object(), target("B")));
    }

    @Test public void failedPlatformDeliveryAndWrongTargetStopTheRestOfTheStack() {
        var steps = new MediaActivitySequence(2);
        Object first = new Object(), second = new Object(), request = new Object();
        steps.add(first, target("A"));
        steps.add(second, target("B"));
        assertTrue(steps.take(first, request, target("A")));
        steps.finish(request, false);
        assertFalse(steps.take(second, new Object(), target("B")));
        var changed = new MediaActivitySequence(1);
        changed.add(first, target("A"));
        assertFalse(changed.take(first, request, target("B")));
        assertFalse(changed.take(first, request, target("A")));
    }

    @Test public void partialListDuplicateStarterOrConcurrentRequestCannotExpandTheGrant() {
        Object first = new Object(), request = new Object();
        var partial = new MediaActivitySequence(2);
        partial.add(first, target("A"));
        assertFalse(partial.take(first, request, target("A")));
        var duplicate = new MediaActivitySequence(2);
        assertTrue(duplicate.add(first, target("A")));
        assertFalse(duplicate.add(first, target("A")));
        var concurrent = new MediaActivitySequence(1);
        concurrent.add(first, target("A"));
        assertTrue(concurrent.take(first, request, target("A")));
        assertFalse(concurrent.take(first, new Object(), target("A")));
        assertFalse(concurrent.matches(request, target("A")));
    }

    @Test(expected = IllegalArgumentException.class) public void moreThan32StepsAreRejected() {
        new MediaActivitySequence(33);
    }
}
