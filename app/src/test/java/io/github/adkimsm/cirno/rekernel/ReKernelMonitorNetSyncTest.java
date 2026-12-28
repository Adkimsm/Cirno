package io.github.adkimsm.cirno.rekernel;

import static org.junit.Assert.assertEquals;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import org.junit.Test;

public class ReKernelMonitorNetSyncTest {

    @Test
    public void reconcilesAddedAndRemovedUids() {
        Set<Integer> monitored = new LinkedHashSet<>(List.of(10001, 10002));
        Set<Integer> desired = new LinkedHashSet<>(List.of(10002, 10003));
        List<Integer> added = new ArrayList<>();
        List<Integer> removed = new ArrayList<>();

        ReKernel.reconcileMonitoredUids(
                monitored,
                desired,
                uid -> {
                    added.add(uid);
                    monitored.add(uid);
                    return true;
                },
                uid -> {
                    removed.add(uid);
                    monitored.remove(uid);
                    return true;
                });

        assertEquals(List.of(10003), added);
        assertEquals(List.of(10001), removed);
        assertEquals(Set.of(10002, 10003), monitored);
    }

    @Test
    public void retainsTrackedStateWhenKernelCommandFails() {
        Set<Integer> monitored = new LinkedHashSet<>(List.of(10001));
        Set<Integer> desired = new LinkedHashSet<>(List.of(10002));

        ReKernel.reconcileMonitoredUids(
                monitored,
                desired,
                uid -> false,
                uid -> false);

        assertEquals(Set.of(10001), monitored);
    }
}
