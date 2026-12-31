package io.github.adkimsm.cirno.configs;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import io.github.adkimsm.cirno.GlobalVars;
import io.github.adkimsm.cirno.configs.checkers.AppConfigs;
import io.github.adkimsm.cirno.configs.policy.PolicyKey;
import io.github.adkimsm.cirno.configs.settings.ApplicationSettings;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

public class PolicyKeyAndAppConfigsFastPathTest {
    private ApplicationSettings previous;

    @Before
    public void setUp() {
        previous = GlobalVars.applicationSettings;
        GlobalVars.applicationSettings = new ApplicationSettings();
    }

    @After
    public void tearDown() {
        GlobalVars.applicationSettings = previous;
    }

    @Test
    public void policyKeyCachesInstancesForPrimaryAndSecondaryUsers() {
        String key0a = PolicyKey.of("com.example.cached", 0);
        String key0b = PolicyKey.of("com.example.cached", 0);
        assertEquals("com.example.cached#0", key0a);
        assertSame(key0a, key0b);

        String key10a = PolicyKey.of("com.example.cached", 10);
        String key10b = PolicyKey.of("com.example.cached", 10);
        assertEquals("com.example.cached#10", key10a);
        assertSame(key10a, key10b);
    }

    @Test
    public void emptyFastPathsReflectDirectAndApiMutationsImmediately() {
        assertFalse(AppConfigs.hasAnyAutostartBlocked());
        assertFalse(AppConfigs.hasAnyBackgroundOomAdj());
        assertFalse(AppConfigs.isAutostartBlocked("com.example.app", 0));
        assertEquals(AppConfigs.BACKGROUND_OOM_ADJ_DEFAULT, AppConfigs.getBackgroundOomAdj("com.example.app", 0));

        GlobalVars.applicationSettings.blockAutostartApps.add(PolicyKey.of("com.example.app", 0));
        assertTrue(AppConfigs.hasAnyAutostartBlocked());
        assertTrue(AppConfigs.isAutostartBlocked("com.example.app", 0));

        GlobalVars.applicationSettings.blockAutostartApps.clear();
        assertFalse(AppConfigs.hasAnyAutostartBlocked());
        assertFalse(AppConfigs.isAutostartBlocked("com.example.app", 0));

        AppConfigs.setBackgroundOomAdj("com.example.app", 0, 500);
        assertTrue(AppConfigs.hasAnyBackgroundOomAdj());
        assertEquals(500, AppConfigs.getBackgroundOomAdj("com.example.app", 0));

        AppConfigs.setBackgroundOomAdj("com.example.app", 0, -1);
        assertFalse(AppConfigs.hasAnyBackgroundOomAdj());
    }
}
