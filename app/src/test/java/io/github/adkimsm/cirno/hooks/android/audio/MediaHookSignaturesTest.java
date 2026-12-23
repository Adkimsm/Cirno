package io.github.adkimsm.cirno.hooks.android.audio;

import android.app.PendingIntent;
import android.content.Context;
import android.os.Bundle;
import android.os.Handler;
import android.os.ResultReceiver;
import android.view.KeyEvent;

import com.android.server.media.MediaSessionService;

import org.junit.Test;

import java.lang.reflect.Method;
import java.util.Arrays;

import static org.junit.Assert.*;

public class MediaHookSignaturesTest {
    static class Dispatch {
        void dispatchMediaKeyEventLocked(String pkg, int pid, int uid, boolean system,
                KeyEvent event, boolean wakeLock) {}
    }
    static class WrongDispatch {
        boolean dispatchMediaKeyEventLocked(String pkg, int pid, int uid, boolean system,
                KeyEvent event, boolean wakeLock) { return true; }
        void dispatchMediaKeyEventLocked(String pkg, int pid, int uid, KeyEvent event,
                boolean system, boolean wakeLock) {}
        void dispatchMediaKeyEventLocked(String pkg, int pid, int uid, boolean system,
                KeyEvent event, boolean wakeLock, int extra) {}
    }
    static class Holder {
        boolean send(Context context, KeyEvent event, String pkg, int result,
                PendingIntent.OnFinished finished, Handler handler, long duration) { return true; }
        boolean send(Context context, KeyEvent event, String pkg, int result,
                PendingIntent.OnFinished finished, Handler handler, int duration) { return true; }
    }
    static class HolderWithService {
        boolean send(Context context, KeyEvent event, MediaSessionService service, String pkg,
                int pid, int uid, String reportedPkg, int result,
                PendingIntent.OnFinished finished, Handler handler) { return true; }
        boolean send(Context context, KeyEvent event, MediaSessionService service, String pkg,
                int pid, int uid, String reportedPkg, int result,
                PendingIntent.OnFinished finished, Handler handler, long duration) { return true; }
    }
    static class WrongHolderWithService {
        boolean send(Context context, KeyEvent event, MediaSessionService service, String pkg,
                int pid, int uid, String reportedPkg, int result,
                PendingIntent.OnFinished finished, Handler handler, int duration) { return true; }
        boolean send(Context context, KeyEvent event, Object service, String pkg,
                int pid, int uid, String reportedPkg, int result,
                PendingIntent.OnFinished finished, Handler handler) { return true; }
        void send(Context context, KeyEvent event, MediaSessionService service, String pkg,
                int pid, int uid, String reportedPkg, int result,
                PendingIntent.OnFinished finished, Handler handler) {}
        boolean send(Context context, KeyEvent event, MediaSessionService service, String pkg,
                int pid, int uid, int result, String reportedPkg,
                PendingIntent.OnFinished finished, Handler handler) { return true; }
        boolean send(Context context, KeyEvent event, MediaSessionService service, String pkg,
                int pid, int uid, String reportedPkg, int result,
                Object finished, Handler handler) { return true; }
    }
    static class Controls {
        boolean sendMediaButton(String pkg, int pid, int uid, boolean system,
                KeyEvent event, int sequence, ResultReceiver receiver) { return true; }
        boolean sendMediaButton(String pkg, int pid, int uid, boolean system,
                KeyEvent event) { return true; }
        boolean sendMediaButton(String pkg, KeyEvent event) { return true; }
        void play(String pkg, int pid, int uid) {}
        void play(String pkg) {}
        void playFromMediaId(String pkg, int pid, int uid, String id, Bundle extras) {}
        void seekTo(String pkg, int pid, int uid, long position) {}
        void seekTo(String pkg, int pid, int uid, int position) {}
        void pause(String pkg, int pid, int uid) {}
    }

    @Test public void exactDispatchContractMatchesAndRejectsLookalikes() {
        assertTrue(MediaHookSignatures.isDispatch(Dispatch.class.getDeclaredMethods()[0]));
        for (Method method : WrongDispatch.class.getDeclaredMethods())
            assertFalse(MediaHookSignatures.isDispatch(method));
    }

    @Test public void holderRequiresLongDurationAndPlatformCallbackTypes() {
        assertEquals(1, Arrays.stream(Holder.class.getDeclaredMethods())
                .filter(MediaHookSignatures::isHolderSend).count());
    }

    @Test public void backportedHolderAcceptsExactServiceContractWithoutSdkCheck() {
        for (Method method : HolderWithService.class.getDeclaredMethods())
            assertTrue(method.toString(), MediaHookSignatures.isHolderSend(method));
    }

    @Test public void serviceHolderRejectsWrongTypesReturnAndArgumentOrder() {
        for (Method method : WrongHolderWithService.class.getDeclaredMethods())
            assertFalse(MediaHookSignatures.isHolderSend(method));
    }

    @Test public void sessionAndControllerContractsAreNotMixed() {
        assertEquals(5, Arrays.stream(Controls.class.getDeclaredMethods())
                .filter(method -> MediaHookSignatures.isControl(method, false)).count());
        assertEquals(2, Arrays.stream(Controls.class.getDeclaredMethods())
                .filter(method -> MediaHookSignatures.isControl(method, true)).count());
        assertEquals(1, Arrays.stream(Controls.class.getDeclaredMethods())
                .filter(MediaHookSignatures::isSessionButton).count());
    }
}
