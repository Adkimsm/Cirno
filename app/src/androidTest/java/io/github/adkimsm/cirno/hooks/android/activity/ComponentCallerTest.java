package io.github.adkimsm.cirno.hooks.android.activity;

import android.content.pm.ApplicationInfo;
import android.os.Binder;
import android.os.IBinder;
import android.os.IInterface;

import androidx.test.ext.junit.runners.AndroidJUnit4;

import org.junit.Test;
import org.junit.runner.RunWith;

import io.github.adkimsm.cirno.services.BackgroundStartPolicy.CallerState;

import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class ComponentCallerTest {
    static final class Thread implements IInterface {
        final IBinder binder = new Binder();
        @Override public IBinder asBinder() { return binder; }
    }

    static final class Window {
        int mUid = 10001;
        int pid = 42;
        final ApplicationInfo mInfo = new ApplicationInfo();
        Thread thread = new Thread();
        boolean visible;
        Window() { mInfo.uid = mUid; mInfo.packageName = "probe.caller"; }
        public int getPid() { return pid; }
        public IInterface getThread() { return thread; }
        public boolean hasVisibleActivities() { return visible; }
    }

    static final class Source {
        Object app;
        boolean finishing;
        boolean visible = true;
        public boolean isVisible() { return visible; }
    }

    @Test public void completeOrdinaryProcessNeedsVisibleActivityToBecomeForeground() {
        var caller = new Window();
        assertEquals(CallerState.BACKGROUND, ComponentCaller.fromWindowProcess(caller, 10001, 42, caller.thread, null));
        caller.visible = true;
        assertEquals(CallerState.FOREGROUND, ComponentCaller.fromWindowProcess(caller, 10001, 42, caller.thread, null));
        assertEquals(CallerState.UNKNOWN, ComponentCaller.fromWindowProcess(caller, 10002, 42, caller.thread, null));
        assertEquals(CallerState.UNKNOWN, ComponentCaller.fromWindowProcess(caller, 10001, 43, caller.thread, null));
        assertEquals(CallerState.UNKNOWN, ComponentCaller.fromWindowProcess(caller, 10001, 42, new Thread(), null));
    }

    @Test public void sourceActivityMustBelongToActualProcessAndRemainVisible() {
        var caller = new Window();
        var source = new Source();
        source.app = caller;
        assertEquals(CallerState.FOREGROUND, ComponentCaller.fromWindowProcess(caller, 10001, 42, caller.thread, source));
        source.finishing = true;
        assertEquals(CallerState.BACKGROUND, ComponentCaller.fromWindowProcess(caller, 10001, 42, caller.thread, source));
        source.finishing = false;
        source.app = new Window();
        assertEquals(CallerState.BACKGROUND, ComponentCaller.fromWindowProcess(caller, 10001, 42, caller.thread, source));
    }

    @Test public void visibleSystemUiResolverAndIsolatedIdentityDoNotBecomeOrdinaryForegroundCallers() {
        var caller = new Window();
        caller.visible = true;
        for (String pkg : new String[]{"android", "com.android.systemui", "com.android.intentresolver"}) {
            caller.mInfo.packageName = pkg;
            assertEquals(CallerState.UNKNOWN, ComponentCaller.fromWindowProcess(caller, 10001, 42, caller.thread, null));
        }
        caller.mInfo.packageName = "probe.caller";
        caller.mUid = caller.mInfo.uid = 99001;
        assertEquals(CallerState.UNKNOWN, ComponentCaller.fromWindowProcess(caller, 99001, 42, caller.thread, null));
    }
}
