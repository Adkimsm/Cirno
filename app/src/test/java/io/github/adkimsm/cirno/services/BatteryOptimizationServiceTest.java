package io.github.adkimsm.cirno.services;

import org.junit.After;
import org.junit.Test;

import java.lang.reflect.Field;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import io.github.adkimsm.cirno.GlobalVars;
import io.github.adkimsm.cirno.configs.settings.GlobalSettings;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class BatteryOptimizationServiceTest {
    @After
    public void resetState() throws Exception {
        setController(null);
        setSyncing(false);
        BatteryOptimizationService.restoreManagedPackages(Set.of());
        GlobalVars.globalSettings = null;
    }

    @Test
    public void batchReadsOneSnapshotAndPreservesOrderAcrossUsers() throws Exception {
        Controller controller = new Controller();
        controller.mPowerSaveWhitelistUserApps.put("app.allowlisted", 10001);
        setController(controller);

        int[] states = BatteryOptimizationService.getBatteryOptimizationStates(
                List.of("app.optimized", "app.allowlisted", "app.allowlisted", "", "app.invalidUser"),
                new int[]{0, 0, 10, 0, -1});

        assertArrayEquals(new int[]{1, 0, 0, -1, -1}, states);
        assertEquals(1, controller.mPowerSaveWhitelistUserApps.reads);
    }

    @Test
    public void missingControllerKeepsEveryStateUnknown() {
        assertArrayEquals(new int[]{-1, -1}, BatteryOptimizationService.getBatteryOptimizationStates(
                List.of("app.one", "app.two"), new int[]{0, 10}));
    }

    @Test(expected = IllegalArgumentException.class)
    public void mismatchedUsersAreRejected() {
        BatteryOptimizationService.getBatteryOptimizationStates(List.of("app.one"), new int[0]);
    }

    @Test
    public void validSecondaryUserExemptionSurvivesConflictingPreference() {
        Map<String, Boolean> configured = Map.of("app.clone#0", true, "app.clone#999", false);
        Map<String, BatteryOptimizationService.Target> targets = BatteryOptimizationService.getTargets(
                configured, "app.clone", (pkg, userId) -> userId == 999 ? Boolean.FALSE : null);

        assertEquals(Map.of("app.clone", BatteryOptimizationService.Target.ALLOWLIST), targets);
        assertEquals(targets, BatteryOptimizationService.getTargets(
                configured, null, (pkg, userId) -> userId == 999 ? Boolean.FALSE : null));
    }

    @Test
    public void failedLookupProtectsPackageWhileSystemAppsAreExcluded() {
        assertEquals(Map.of("app.unavailable", BatteryOptimizationService.Target.UNKNOWN),
                BatteryOptimizationService.getTargets(
                        Map.of("app.unavailable#999", false, "app.system#999", false),
                        null, (pkg, userId) -> pkg.equals("app.system") ? Boolean.TRUE : null));
    }

    @Test
    public void explicitUserZeroPreferenceOverridesLegacyKey() {
        assertEquals(Map.of("app.legacy", BatteryOptimizationService.Target.ALLOWLIST),
                BatteryOptimizationService.getTargets(Map.of("app.legacy", false), null, (pkg, userId) -> false));
        assertEquals(Map.of("app.legacy", BatteryOptimizationService.Target.OPTIMIZE),
                BatteryOptimizationService.getTargets(
                        Map.of("app.legacy", false, "app.legacy#0", true), null, (pkg, userId) -> false));
    }

    @Test
    public void explicitOptimizeTargetExcludesSystemAndUnknownOnlyEntries() {
        Map<String, Boolean> configured = Map.of(
                "app.user#0", true,
                "app.system#0", true,
                "app.missing#0", true);
        Map<String, BatteryOptimizationService.Target> targets = BatteryOptimizationService.getTargets(
                configured, null, (pkg, userId) -> switch (pkg) {
                    case "app.user" -> Boolean.FALSE;
                    case "app.system" -> Boolean.TRUE;
                    default -> null;
                });

        assertEquals(Map.of("app.user", BatteryOptimizationService.Target.OPTIMIZE), targets);
    }

    @Test
    public void unknownExemptionOverridesExplicitOptimizeAcrossUsers() {
        Map<String, Boolean> protectedCase = Map.of("app.clone#0", true, "app.clone#999", false);
        assertEquals(Map.of("app.clone", BatteryOptimizationService.Target.UNKNOWN),
                BatteryOptimizationService.getTargets(
                        protectedCase, null, (pkg, userId) -> userId == 0 ? Boolean.FALSE : null));

        Map<String, Boolean> staleOptimizeCase = Map.of("app.clone#0", true, "app.clone#999", true);
        assertEquals(Map.of("app.clone", BatteryOptimizationService.Target.OPTIMIZE),
                BatteryOptimizationService.getTargets(
                        staleOptimizeCase, null, (pkg, userId) -> userId == 0 ? Boolean.FALSE : null));
    }

    @Test
    public void explicitRemoveClearsAllowlistWithoutManagedHistoryWhileImplicitKeepsProtection() throws Exception {
        GlobalSettings settings = new GlobalSettings();
        settings.batteryOptimizationMode = GlobalSettings.BATTERY_OPT_MODE_APP;
        GlobalVars.globalSettings = settings;

        Controller controller = new Controller();
        controller.mPowerSaveWhitelistUserApps.put("app.existing", 10001);
        setController(controller);

        assertEquals(BatteryOptimizationService.Update.UNCHANGED,
                BatteryOptimizationService.updateWhitelist(controller, "app.existing", false, false));
        assertTrue(controller.mPowerSaveWhitelistUserApps.containsKey("app.existing"));

        assertEquals(BatteryOptimizationService.Update.CHANGED,
                BatteryOptimizationService.updateWhitelist(controller, "app.existing", false, true));
        assertFalse(controller.mPowerSaveWhitelistUserApps.containsKey("app.existing"));
    }

    @Test
    public void waitForSyncIdleWaitsForReleaseAndRespectsTimeout() throws Exception {
        Object lock = getLock();
        setSyncing(true);
        synchronized (lock) {
            assertFalse(BatteryOptimizationService.waitForSyncIdleLocked(20));
        }

        Thread releaser = new Thread(() -> {
            try {
                Thread.sleep(30);
            } catch (InterruptedException ignored) {
            }
            synchronized (lock) {
                try {
                    setSyncing(false);
                } catch (Exception ignored) {
                }
                lock.notifyAll();
            }
        });
        releaser.start();
        synchronized (lock) {
            assertTrue(BatteryOptimizationService.waitForSyncIdleLocked(500));
        }
        releaser.join(500);
    }

    @Test
    public void managedPackagesSnapshotRoundTrips() {
        BatteryOptimizationService.restoreManagedPackages(Set.of("app.a", "app.b", ""));
        assertEquals(Set.of("app.a", "app.b"), BatteryOptimizationService.saveManagedPackages());
    }

    @Test
    public void systemWhitelistAppIsReportedAsDisabled() throws Exception {
        SystemWhitelistController controller = new SystemWhitelistController();
        controller.mPowerSaveWhitelistApps.put("com.miui.face", 1000);
        controller.mPowerSaveWhitelistUserApps.put("app.user.allowlisted", 10001);
        setController(controller);

        assertEquals(BatteryOptimizationService.BatteryOptimizationState.DISABLED,
                BatteryOptimizationService.getBatteryOptimizationState("com.miui.face", 0));
        assertArrayEquals(new int[]{0, 0, 1}, BatteryOptimizationService.getBatteryOptimizationStates(
                List.of("com.miui.face", "app.user.allowlisted", "app.user.optimized"),
                new int[]{0, 0, 0}));
    }

    @Test
    public void globalSettingsUnknownModeFallsBackToDisabled() {
        GlobalSettings nullMode = new GlobalSettings();
        nullMode.batteryOptimizationMode = null;
        assertEquals(GlobalSettings.BATTERY_OPT_MODE_DISABLED,
                GlobalSettings.ensureInitialized(nullMode).batteryOptimizationMode);

        GlobalSettings unknownMode = new GlobalSettings();
        unknownMode.batteryOptimizationMode = "unexpected";
        assertEquals(GlobalSettings.BATTERY_OPT_MODE_DISABLED,
                GlobalSettings.ensureInitialized(unknownMode).batteryOptimizationMode);
    }

    private static void setController(Object value) throws Exception {
        // Avoid the real setter's system_server scheduling side effects in this unit test.
        Field field = BatteryOptimizationService.class.getDeclaredField("controller");
        field.setAccessible(true);
        field.set(null, value);
    }

    private static void setSyncing(boolean value) throws Exception {
        Field field = BatteryOptimizationService.class.getDeclaredField("syncing");
        field.setAccessible(true);
        field.setBoolean(null, value);
    }

    private static Object getLock() throws Exception {
        Field field = BatteryOptimizationService.class.getDeclaredField("LOCK");
        field.setAccessible(true);
        return field.get(null);
    }

    public static class Controller {
        public final CountingWhitelist mPowerSaveWhitelistUserApps = new CountingWhitelist();

        public void addPowerSaveWhitelistAppsInternal(List<String> packages) {
            for (String pkg : packages) {
                mPowerSaveWhitelistUserApps.put(pkg, 10000);
            }
        }

        public void removePowerSaveWhitelistAppInternal(String packageName) {
            mPowerSaveWhitelistUserApps.remove(packageName);
        }
    }

    public static final class SystemWhitelistController extends Controller {
        public final CountingWhitelist mPowerSaveWhitelistApps = new CountingWhitelist();
    }

    public static final class CountingWhitelist extends HashMap<String, Integer> {
        int reads;

        @Override
        public Set<String> keySet() {
            reads++;
            return super.keySet();
        }
    }
}
