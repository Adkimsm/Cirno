package io.github.adkimsm.cirno.hooks.android.activity;

import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.ApplicationInfo;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import org.junit.Test;
import org.junit.runner.RunWith;

import io.github.adkimsm.cirno.reflect.CakeReflection;
import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class ContinuationTargetTest {
    private ActivityInfo activity(String name, int uid, long version) {
        var info = new ActivityInfo();
        info.packageName = "probe.target";
        info.name = name;
        info.applicationInfo = new ApplicationInfo();
        info.applicationInfo.packageName = info.packageName;
        info.applicationInfo.uid = uid;
        CakeReflection.setLongField(info.applicationInfo, "longVersionCode", version);
        return info;
    }

    @Test public void continuationBindsExactTargetUserVersionAndRouting() {
        var info = activity("probe.target.Main", 1012345, 7);
        var intent = new Intent("probe.OPEN").setComponent(new ComponentName(info.packageName, info.name));
        var target = new ActivityStartGateHook.ContinuationTarget(info.packageName, info.name, info.applicationInfo.uid, 10, 7, intent);
        assertTrue(target.matches(info, intent));
        assertTrue(target.matches(info, new Intent(intent).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)));
        assertFalse(target.matches(activity(info.name, 12345, 7), intent));
        assertFalse(target.matches(activity(info.name, 1012345, 8), intent));
        assertFalse(target.matches(activity("probe.target.Other", 1012345, 7), intent));
        assertFalse(target.matches(info, new Intent(intent).setAction("probe.OTHER")));
        assertFalse(target.matches(info, null));
    }

    @Test public void finalBindingCopiesIntentAndRejectsLaterRedirect() {
        var info = activity("probe.target.Main", 12345, 1);
        var intent = new Intent("probe.OPEN").setComponent(new ComponentName(info.packageName, info.name));
        var target = new ActivityStartGateHook.ContinuationTarget(info.packageName, info.name, info.applicationInfo.uid, 0, 1, intent);
        var bound = target.bind(info, intent);
        assertNotNull(bound);
        assertNotSame(intent, bound.intent());
        intent.setAction("probe.CHANGED");
        assertFalse(bound.matches(info, intent));
        assertNull(bound.bind(activity("probe.target.Other", 12345, 1), intent));
    }
}
