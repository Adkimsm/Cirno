package io.github.adkimsm.cirno.utils;

import android.content.pm.ApplicationInfo;
import android.os.Process;

import org.junit.Test;

import io.github.adkimsm.cirno.CommonConstants;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class SystemAppExemptionTest {
    @Test
    public void isSystemAppRecognizesPrimaryAndMultiUserSystemUids() {
        assertTrue(PKGUtils.isSystemApp(Process.SYSTEM_UID, 0));
        assertTrue(PKGUtils.isSystemApp(Process.FIRST_APPLICATION_UID - 1, 0));
        assertTrue(PKGUtils.isSystemApp(999 * 100_000 + Process.SYSTEM_UID, 0));
        assertTrue(PKGUtils.isSystemApp(10 * 100_000 + 2000, 0));
    }

    @Test
    public void isSystemAppRecognizesSystemFlagsAndRejectsOrdinaryApps() {
        int appUid = Process.FIRST_APPLICATION_UID + 123;
        int workAppUid = 10 * 100_000 + appUid;

        assertFalse(PKGUtils.isSystemApp(appUid, 0));
        assertFalse(PKGUtils.isSystemApp(workAppUid, 0));
        assertTrue(PKGUtils.isSystemApp(appUid, ApplicationInfo.FLAG_SYSTEM));
        assertTrue(PKGUtils.isSystemApp(appUid, ApplicationInfo.FLAG_UPDATED_SYSTEM_APP));
        assertTrue(PKGUtils.isSystemApp(workAppUid, ApplicationInfo.FLAG_SYSTEM));
    }

    @Test
    public void isSystemAppTreatsNullInfoAsSystem() {
        assertTrue(PKGUtils.isSystemApp(null));
    }

    @Test
    public void builtInWhitelistCoversCommonClockPackages() {
        String[] clocks = {
                "com.android.deskclock",
                "com.android.alarmclock",
                "com.coloros.alarmclock",
                "com.oplus.alarmclock",
                "com.google.android.deskclock",
                "com.android.BBKClock",
                "com.hihonor.deskclock",
                "com.huawei.deskclock",
                "com.sec.android.app.clockpackage",
                "com.oneplus.deskclock",
                "cn.nubia.deskclock.preset"
        };
        for (String pkg : clocks) {
            assertTrue("Expected clock package in built-in whitelist: " + pkg,
                    CommonConstants.isWhitelistApps(pkg));
        }
    }
}
