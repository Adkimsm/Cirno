package io.github.adkimsm.cirno.hooks.android.activity;

import org.junit.Test;

import static org.junit.Assert.*;

public class ComponentCallerIdentityTest {
    @Test public void sharedUidAndWorkProfileStayOrdinaryButSystemAndSandboxDoNot() {
        assertTrue(ComponentCaller.ordinary(10001, "probe.app"));
        assertTrue(ComponentCaller.ordinary(1010001, "probe.app"));
        assertFalse(ComponentCaller.ordinary(1000, "probe.app"));
        assertFalse(ComponentCaller.ordinary(20001, "probe.app"));
        assertFalse(ComponentCaller.ordinary(99001, "probe.app"));
        assertFalse(ComponentCaller.ordinary(-1, "probe.app"));
        assertFalse(ComponentCaller.ordinary(10001, null));
        assertFalse(ComponentCaller.ordinary(10001, "com.android.systemui"));
        assertFalse(ComponentCaller.ordinary(10001, "com.android.intentresolver"));
    }
}
