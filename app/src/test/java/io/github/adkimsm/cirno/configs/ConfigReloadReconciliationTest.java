package io.github.adkimsm.cirno.configs;

import org.junit.Test;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import io.github.adkimsm.cirno.configs.policy.FreezeExemption;
import io.github.adkimsm.cirno.configs.policy.PolicyKey;
import io.github.adkimsm.cirno.configs.settings.ApplicationSettings;
import io.github.adkimsm.cirno.configs.settings.GlobalSettings;
import io.github.adkimsm.cirno.services.FreezerService;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

public class ConfigReloadReconciliationTest {

    @Test
    public void diffSkipsAllSubsystemsWhenConfigIsUnchangedOrOnlyLiveReadFieldsChange() {
        GlobalSettings oldGlobal = new GlobalSettings();
        GlobalSettings newGlobal = new GlobalSettings();
        newGlobal.logLevel = GlobalSettings.LOG_LEVEL_DEBUG;
        newGlobal.freezeDelay = 12;
        newGlobal.wakeFreezeDelay = 45;
        newGlobal.networkSpeedThreshold = 204800;

        ApplicationSettings oldApps = new ApplicationSettings();
        ApplicationSettings newApps = new ApplicationSettings();
        newApps.blockAutostartApps.add(PolicyKey.of("com.example.auto", 0));

        ConfigFileObserver.ConfigChangeSet changeSet = ConfigFileObserver.diff(oldGlobal, newGlobal, oldApps, newApps);
        assertFalse(changeSet.hasAnySubsystemChange());
    }

    @Test
    public void diffTargetsOnlyAffectedSubsystemsForWhitelistAndOomAdjAndNetworkMessage() {
        GlobalSettings global = new GlobalSettings();

        // Only whitelist changed -> freezer reconcile + vendor net sync only
        ApplicationSettings oldApps = new ApplicationSettings();
        ApplicationSettings whiteApps = new ApplicationSettings();
        whiteApps.whiteApps.add(PolicyKey.of("com.example.white", 0));
        ConfigFileObserver.ConfigChangeSet whiteChange = ConfigFileObserver.diff(global, global, oldApps, whiteApps);
        assertTrue(whiteChange.freezerReconcileNeeded);
        assertTrue(whiteChange.vendorNetSyncNeeded);
        assertFalse(whiteChange.freezerModeChanged);
        assertFalse(whiteChange.rekernelSyncNeeded);
        assertFalse(whiteChange.batteryOptimizationNeeded);
        assertFalse(whiteChange.networkSpeedMonitorNeeded);
        assertFalse(whiteChange.notificationRefreshNeeded);
        assertFalse(whiteChange.audioEvidenceNeeded);
        assertFalse(whiteChange.locationEvidenceNeeded);
        assertFalse(whiteChange.recordingEvidenceNeeded);
        assertTrue(whiteChange.changedOomAdjKeys.isEmpty());

        // Only backgroundOomAdj changed -> only changed valid keys returned, no freezer/other subsystems
        ApplicationSettings oomOld = new ApplicationSettings();
        oomOld.backgroundOomAdjApps.put(PolicyKey.of("com.example.same", 0), 200);
        oomOld.backgroundOomAdjApps.put(PolicyKey.of("com.example.updated", 0), 500);
        oomOld.backgroundOomAdjApps.put(PolicyKey.of("com.example.removed", 0), 800);

        ApplicationSettings oomNew = new ApplicationSettings();
        oomNew.backgroundOomAdjApps.put(PolicyKey.of("com.example.same", 0), 200);
        oomNew.backgroundOomAdjApps.put(PolicyKey.of("com.example.updated", 0), 100);
        oomNew.backgroundOomAdjApps.put(PolicyKey.of("com.example.added", 10), 300);
        oomNew.backgroundOomAdjApps.put(PolicyKey.of("com.example.invalid", 0), -5);

        ConfigFileObserver.ConfigChangeSet oomChange = ConfigFileObserver.diff(global, global, oomOld, oomNew);
        assertEquals(
                Set.of(PolicyKey.of("com.example.updated", 0), PolicyKey.of("com.example.added", 10)),
                oomChange.changedOomAdjKeys);
        assertFalse(oomChange.freezerReconcileNeeded);
        assertFalse(oomChange.vendorNetSyncNeeded);
        assertFalse(oomChange.batteryOptimizationNeeded);

        // Only networkMessageApps changed -> ReKernel + vendor net sync only
        ApplicationSettings netNew = new ApplicationSettings();
        netNew.networkMessageApps.add(PolicyKey.of("com.example.im", 0));
        ConfigFileObserver.ConfigChangeSet netChange = ConfigFileObserver.diff(global, global, oldApps, netNew);
        assertTrue(netChange.rekernelSyncNeeded);
        assertTrue(netChange.vendorNetSyncNeeded);
        assertFalse(netChange.freezerReconcileNeeded);
        assertFalse(netChange.batteryOptimizationNeeded);
        assertFalse(netChange.audioEvidenceNeeded);
    }

    @Test
    public void diffCollectsNewlyAllowedAudioKeysAndHandlesBlacklistInteractions() {
        GlobalSettings global = new GlobalSettings();
        String existingKey = PolicyKey.of("com.example.existing", 0);
        String addedKey = PolicyKey.of("com.example.added", 0);
        String unblacklistedKey = PolicyKey.of("com.example.unblack", 0);
        String blacklistedKey = PolicyKey.of("com.example.black", 0);

        ApplicationSettings oldApps = new ApplicationSettings();
        oldApps.backgroundPlayApps.add(existingKey);
        oldApps.backgroundPlayApps.add(unblacklistedKey);
        oldApps.blackApps.add(unblacklistedKey);

        ApplicationSettings newApps = new ApplicationSettings();
        newApps.backgroundPlayApps.add(existingKey);
        newApps.backgroundPlayApps.add(addedKey);
        newApps.backgroundPlayApps.add(unblacklistedKey);
        newApps.backgroundPlayApps.add(blacklistedKey);
        newApps.blackApps.add(blacklistedKey);

        ConfigFileObserver.ConfigChangeSet change = ConfigFileObserver.diff(global, global, oldApps, newApps);
        assertTrue(change.audioEvidenceNeeded);
        assertTrue(change.notificationRefreshNeeded);
        assertTrue(change.locationEvidenceNeeded);
        assertTrue(change.recordingEvidenceNeeded);
        assertEquals(Set.of(addedKey, unblacklistedKey), change.newlyAllowedAudioKeys);
    }

    @Test
    public void diffDetectsBatteryOptimizationChangesOnlyWhenModeOrAppMapChanges() {
        GlobalSettings oldGlobal = new GlobalSettings();
        GlobalSettings newGlobal = new GlobalSettings();
        ApplicationSettings oldApps = new ApplicationSettings();
        ApplicationSettings newApps = new ApplicationSettings();

        assertFalse(ConfigFileObserver.diff(oldGlobal, newGlobal, oldApps, newApps).batteryOptimizationNeeded);

        newGlobal.batteryOptimizationMode = GlobalSettings.BATTERY_OPT_MODE_APP;
        assertTrue(ConfigFileObserver.diff(oldGlobal, newGlobal, oldApps, newApps).batteryOptimizationNeeded);

        oldGlobal.batteryOptimizationMode = GlobalSettings.BATTERY_OPT_MODE_APP;
        newApps.batteryOptimizationApps.put(PolicyKey.of("com.example.app", 0), false);
        assertTrue(ConfigFileObserver.diff(oldGlobal, newGlobal, oldApps, newApps).batteryOptimizationNeeded);
    }

    @Test
    public void shouldTriggerFreezeOnConfigChangeMatchesTighteningRulesOnly() {
        String pkg = "com.example.target";
        int userId = 0;
        String appKey = PolicyKey.of(pkg, userId);
        List<String> procs = List.of(pkg, pkg + ":push");

        // Closing whitelist triggers freeze
        ApplicationSettings whiteOld = new ApplicationSettings();
        whiteOld.whiteApps.add(appKey);
        ApplicationSettings empty = new ApplicationSettings();
        assertTrue(FreezerService.shouldTriggerFreezeOnConfigChange(pkg, userId, procs, whiteOld, empty));
        assertFalse(FreezerService.shouldTriggerFreezeOnConfigChange(pkg, userId, procs, empty, whiteOld));

        // Enabling blacklist triggers freeze
        ApplicationSettings blackNew = new ApplicationSettings();
        blackNew.blackApps.add(appKey);
        assertTrue(FreezerService.shouldTriggerFreezeOnConfigChange(pkg, userId, procs, empty, blackNew));
        assertFalse(FreezerService.shouldTriggerFreezeOnConfigChange(pkg, userId, procs, blackNew, empty));

        // Removing process exclusion (NONE -> FREEZE) triggers freeze for alive process
        ApplicationSettings exclOld = new ApplicationSettings();
        exclOld.frozenProcessExclusions.add(appKey + "#" + pkg + ":push");
        assertTrue(FreezerService.shouldTriggerFreezeOnConfigChange(pkg, userId, procs, exclOld, empty));
        assertFalse(FreezerService.shouldTriggerFreezeOnConfigChange(pkg, userId, List.of(pkg), exclOld, empty));

        // Adding killed process (* -> KILL) triggers freeze for alive process
        ApplicationSettings killNew = new ApplicationSettings();
        killNew.killedProcesses.add(appKey + "#" + pkg + ":push");
        assertTrue(FreezerService.shouldTriggerFreezeOnConfigChange(pkg, userId, procs, empty, killNew));
        assertFalse(FreezerService.shouldTriggerFreezeOnConfigChange(pkg, userId, List.of(pkg), empty, killNew));

        // Removing an exemption capability triggers freeze
        ApplicationSettings speedOld = new ApplicationSettings();
        speedOld.networkSpeedApps.add(appKey);
        assertTrue(FreezerService.shouldTriggerFreezeOnConfigChange(pkg, userId, procs, speedOld, empty));

        // Unrelated package change does not trigger freeze
        ApplicationSettings otherWhite = new ApplicationSettings();
        otherWhite.whiteApps.add(PolicyKey.of("com.example.other", 0));
        assertFalse(FreezerService.shouldTriggerFreezeOnConfigChange(pkg, userId, procs, otherWhite, empty));
    }

    @Test
    public void shouldCancelPendingFreezePreservesTransientAndPushTimers() {
        assertTrue(FreezerService.shouldCancelPendingFreeze(FreezeExemption.WHITELIST));
        assertTrue(FreezerService.shouldCancelPendingFreeze(FreezeExemption.SYSTEM));
        assertTrue(FreezerService.shouldCancelPendingFreeze(FreezeExemption.VISIBLE));
        assertTrue(FreezerService.shouldCancelPendingFreeze(FreezeExemption.ONGOING_NOTIFICATION));

        assertFalse(FreezerService.shouldCancelPendingFreeze(FreezeExemption.WAITING_PUSH_RESPONSE));
        assertFalse(FreezerService.shouldCancelPendingFreeze(FreezeExemption.NETWORK_SPEED));
        assertFalse(FreezerService.shouldCancelPendingFreeze(FreezeExemption.LOCATION));
        assertFalse(FreezerService.shouldCancelPendingFreeze(FreezeExemption.RECORDING));
        assertFalse(FreezerService.shouldCancelPendingFreeze(FreezeExemption.AUDIO));
        assertFalse(FreezerService.shouldCancelPendingFreeze(null));
    }

    @Test
    public void reconcileVendorMonitoredUidsAddsNewAndRemovesRevokedWithoutLeak() {
        Set<Integer> monitored = new LinkedHashSet<>(List.of(10001, 10002));
        Set<Integer> desired = new LinkedHashSet<>(List.of(10002, 10003));
        List<Integer> added = new ArrayList<>();
        List<Integer> removed = new ArrayList<>();

        FreezerService.reconcileVendorMonitoredUids(
                monitored,
                desired,
                uid -> {
                    added.add(uid);
                    monitored.add(uid);
                },
                uid -> {
                    removed.add(uid);
                    monitored.remove(uid);
                });

        assertEquals(List.of(10003), added);
        assertEquals(List.of(10001), removed);
        assertEquals(Set.of(10002, 10003), monitored);
    }

    @Test
    public void pendingFreezerBatchPreservesEarliestOldAndLatestNewAcrossRapidMerges() {
        ConfigFileObserver.PendingFreezerBatch batch = new ConfigFileObserver.PendingFreezerBatch();
        ApplicationSettings s0 = new ApplicationSettings();
        ApplicationSettings s1 = new ApplicationSettings();
        ApplicationSettings s2 = new ApplicationSettings();

        batch.merge(GlobalSettings.FREEZER_MODE_UID, GlobalSettings.FREEZER_MODE_FROZEN, s0, s1, true, false);
        batch.merge(GlobalSettings.FREEZER_MODE_FROZEN, GlobalSettings.FREEZER_MODE_UID, s1, s2, false, true);

        ConfigFileObserver.FreezerReconcileSnapshot snapshot = batch.take();
        assertNotNull(snapshot);
        assertEquals(GlobalSettings.FREEZER_MODE_UID, snapshot.oldMode);
        assertEquals(GlobalSettings.FREEZER_MODE_UID, snapshot.newMode);
        assertSame(s0, snapshot.oldApps);
        assertSame(s2, snapshot.newApps);
        assertTrue(snapshot.reconcile);
        assertTrue(snapshot.vendorNetSync);
        assertNull(batch.take());
    }
}
