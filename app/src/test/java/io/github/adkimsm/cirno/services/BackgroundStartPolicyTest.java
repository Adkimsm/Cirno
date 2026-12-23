package io.github.adkimsm.cirno.services;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class BackgroundStartPolicyTest {
    @Test
    public void backgroundDecisionUsesIndependentOrBranches() {
        assertDecision(BackgroundStartPolicy.Decision.ALLOW, false, false);
        assertDecision(BackgroundStartPolicy.Decision.BLOCK, true, false);
        assertDecision(BackgroundStartPolicy.Decision.BLOCK, false, true);
        assertDecision(BackgroundStartPolicy.Decision.BLOCK, true, true);
    }

    @Test
    public void unknownEvidenceDoesNotBecomeBackgroundOrUnrestricted() {
        assertEquals(BackgroundStartPolicy.Decision.UNKNOWN,
                BackgroundStartPolicy.evaluate(BackgroundStartPolicy.CallerState.UNKNOWN,
                        false, false, false).decision());
        assertEquals(BackgroundStartPolicy.Decision.UNKNOWN,
                BackgroundStartPolicy.evaluate(BackgroundStartPolicy.CallerState.UNKNOWN,
                        false, true, true).decision());
        assertEquals(BackgroundStartPolicy.Decision.UNKNOWN,
                BackgroundStartPolicy.evaluate(BackgroundStartPolicy.CallerState.BACKGROUND,
                        false, null, false).decision());
        assertEquals(BackgroundStartPolicy.Decision.BLOCK,
                BackgroundStartPolicy.evaluate(BackgroundStartPolicy.CallerState.BACKGROUND,
                        false, true, null).decision());
    }

    @Test
    public void foregroundAndSpecificAuthorizationDoNotOverridePlatformChecksButAllowModuleGate() {
        assertEquals(BackgroundStartPolicy.Decision.ALLOW,
                BackgroundStartPolicy.evaluate(BackgroundStartPolicy.CallerState.FOREGROUND,
                        false, true, true).decision());
        assertEquals(BackgroundStartPolicy.Decision.ALLOW,
                BackgroundStartPolicy.evaluate(BackgroundStartPolicy.CallerState.BACKGROUND,
                        true, true, true).decision());
    }

    private static void assertDecision(BackgroundStartPolicy.Decision expected,
            boolean frozen, boolean autostartBlocked) {
        assertEquals(expected, BackgroundStartPolicy.evaluate(
                BackgroundStartPolicy.CallerState.BACKGROUND, false, frozen,
                autostartBlocked).decision());
    }
}
