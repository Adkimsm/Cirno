package io.github.adkimsm.cirno.services;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import io.github.adkimsm.cirno.GlobalVars;
import io.github.adkimsm.cirno.configs.policy.PolicyKey;
import io.github.adkimsm.cirno.configs.settings.ApplicationSettings;

import static org.junit.Assert.*;

/** Reads real configuration and cache APIs; a cold decision must never allocate an AppRecord. */
public class BackgroundStartGateTest {
    private ApplicationSettings previous;
    private static final String PACKAGE = "not.installed.cirno.probe";

    @Before public void setUp() {
        previous = GlobalVars.applicationSettings;
        GlobalVars.applicationSettings = new ApplicationSettings();
    }

    @After public void tearDown() { GlobalVars.applicationSettings = previous; }

    @Test public void coldTargetIsBlockedWithoutProcessOrAppRecordWhenConfigured() {
        GlobalVars.applicationSettings.blockAutostartApps.add(PolicyKey.of(PACKAGE, 10));
        assertNull(AppService.peek(PACKAGE, 10));
        var result = BackgroundStartGate.evaluate(PACKAGE, 10, 1010001, BackgroundStartPolicy.CallerState.BACKGROUND, false);
        assertEquals(BackgroundStartPolicy.Decision.BLOCK, result.decision());
        assertEquals(BackgroundStartPolicy.Reason.AUTOSTART_BLOCKED, result.reason());
        assertNull(AppService.peek(PACKAGE, 10));
    }

    @Test public void userSpecificConfigurationAndHotToggleHaveImmediateIndependentEffects() {
        GlobalVars.applicationSettings.blockAutostartApps.add(PolicyKey.of(PACKAGE, 10));
        assertEquals(BackgroundStartPolicy.Decision.ALLOW,
                BackgroundStartGate.evaluate(PACKAGE, 0, 10001, BackgroundStartPolicy.CallerState.BACKGROUND, false).decision());
        GlobalVars.applicationSettings.blockAutostartApps.clear();
        assertEquals(BackgroundStartPolicy.Decision.ALLOW,
                BackgroundStartGate.evaluate(PACKAGE, 10, 1010001, BackgroundStartPolicy.CallerState.BACKGROUND, false).decision());
        var settings = new ApplicationSettings();
        settings.blockAutostartApps.add(PolicyKey.of(PACKAGE, 10));
        GlobalVars.applicationSettings = settings;
        assertEquals(BackgroundStartPolicy.Decision.BLOCK,
                BackgroundStartGate.evaluate(PACKAGE, 10, 1010001, BackgroundStartPolicy.CallerState.BACKGROUND, false).decision());
        assertSame(settings, GlobalVars.applicationSettings);
    }

    @Test public void whitelistingAndDetectionExemptionsDoNotEraseAutostartConfiguration() {
        var settings = GlobalVars.applicationSettings;
        var key = PolicyKey.of(PACKAGE, 0);
        settings.blockAutostartApps.add(key);
        settings.whiteApps.add(key);
        settings.backgroundPlayApps.add(key);
        settings.locationUseApps.add(key);
        assertEquals(BackgroundStartPolicy.Decision.BLOCK,
                BackgroundStartGate.evaluate(PACKAGE, 0, 10001, BackgroundStartPolicy.CallerState.BACKGROUND, false).decision());
        assertTrue(settings.blockAutostartApps.contains(key));
    }

    @Test public void unknownCallerStaysUnknownButExactAuthorizationDoesNotChangeConfiguration() {
        GlobalVars.applicationSettings.blockAutostartApps.add(PolicyKey.of(PACKAGE, 0));
        assertEquals(BackgroundStartPolicy.Decision.UNKNOWN,
                BackgroundStartGate.evaluate(PACKAGE, 0, 10001, BackgroundStartPolicy.CallerState.UNKNOWN, false).decision());
        assertEquals(BackgroundStartPolicy.Decision.ALLOW,
                BackgroundStartGate.evaluate(PACKAGE, 0, 10001, BackgroundStartPolicy.CallerState.BACKGROUND, true).decision());
        assertTrue(GlobalVars.applicationSettings.blockAutostartApps.contains(PolicyKey.of(PACKAGE, 0)));
        assertNull(AppService.peek(PACKAGE, 0));
    }
}
