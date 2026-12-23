package io.github.adkimsm.cirno.services;

import android.content.pm.ApplicationInfo;

import androidx.test.ext.junit.runners.AndroidJUnit4;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.lang.reflect.Field;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import io.github.adkimsm.cirno.GlobalVars;
import io.github.adkimsm.cirno.configs.policy.PolicyKey;
import io.github.adkimsm.cirno.configs.settings.ApplicationSettings;
import io.github.adkimsm.cirno.entity.AppRecord;
import io.github.adkimsm.cirno.virtuals.ProcessRecord;

import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class BackgroundStartGateStateTest {
    private static final String PACKAGE = "io.github.adkimsm.cirno.probe.gate";
    private ApplicationSettings previous;
    private AppRecord record;
    private Map<String, AppRecord> owners;

    static final class SystemProcess {
        int userId;
        int uid = 10001;
        int mPid = 42;
        ApplicationInfo info;
        String processName = PACKAGE;
    }

    @Before @SuppressWarnings("unchecked") public void setUp() throws Exception {
        previous = GlobalVars.applicationSettings;
        GlobalVars.applicationSettings = new ApplicationSettings();
        ApplicationInfo info = new ApplicationInfo();
        info.packageName = PACKAGE;
        info.uid = 10001;
        record = new AppRecord(info);
        Field field = AppService.class.getDeclaredField("APP_RECORD_MAP");
        field.setAccessible(true);
        var records = (Map<Integer, Map<String, AppRecord>>) field.get(null);
        owners = records.computeIfAbsent(record.getUserId(), ignored -> new ConcurrentHashMap<>());
        owners.put(PACKAGE, record);
    }

    @After public void tearDown() {
        if (owners != null) owners.remove(PACKAGE);
        GlobalVars.applicationSettings = previous;
    }

    private ProcessRecord process(int pid, boolean frozen) {
        var actual = new SystemProcess();
        actual.mPid = pid;
        actual.info = record.getApplicationInfo();
        var process = new ProcessRecord(actual);
        process.setFrozen(frozen);
        record.getProcessRecords().add(process);
        return process;
    }

    private BackgroundStartPolicy.Result evaluate(int uid) {
        return BackgroundStartGate.evaluate(PACKAGE, record.getUserId(), uid,
                BackgroundStartPolicy.CallerState.BACKGROUND, false);
    }

    @Test public void currentLiveProcessSnapshotDrivesFreezeBranchEvenWithStaleAppFlag() {
        var process = process(42, true);
        record.setFrozen(false);
        assertEquals(BackgroundStartPolicy.Reason.FROZEN, evaluate(10001).reason());
        process.setFrozen(false);
        record.setFrozen(true);
        assertEquals(BackgroundStartPolicy.Decision.ALLOW, evaluate(10001).decision());
    }

    @Test public void partialFreezeAndFailedThawRemainRestrictedWhileDeadProcessDoesNot() {
        process(0, true);
        var live = process(42, false);
        assertEquals(BackgroundStartPolicy.Decision.ALLOW, evaluate(10001).decision());
        live.setFrozen(true);
        assertEquals(BackgroundStartPolicy.Decision.BLOCK, evaluate(10001).decision());
        record.getProcessRecords().remove(live);
        assertEquals(BackgroundStartPolicy.Decision.ALLOW, evaluate(10001).decision());
    }

    @Test public void unknownUidReuseDoesNotEraseKnownAutostartBranch() {
        process(42, true);
        assertEquals(BackgroundStartPolicy.Decision.UNKNOWN, evaluate(10002).decision());
        GlobalVars.applicationSettings.blockAutostartApps.add(PolicyKey.of(PACKAGE, record.getUserId()));
        assertEquals(BackgroundStartPolicy.Reason.AUTOSTART_BLOCKED, evaluate(10002).reason());
        assertEquals(BackgroundStartPolicy.Reason.FROZEN_AND_AUTOSTART_BLOCKED, evaluate(10001).reason());
        GlobalVars.applicationSettings.blockAutostartApps.clear();
        assertEquals(BackgroundStartPolicy.Reason.FROZEN, evaluate(10001).reason());
    }
}
