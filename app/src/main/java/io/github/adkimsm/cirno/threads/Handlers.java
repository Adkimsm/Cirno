package io.github.adkimsm.cirno.threads;

import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.Process;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import io.github.adkimsm.cirno.GlobalVars;
import io.github.adkimsm.cirno.log.Log;

public class Handlers {
    private static final Object LOCK = new Object();
    private static final List<HandlerThread> THREADS = new CopyOnWriteArrayList<>();
    private static volatile boolean shutDown = false;

    public static final Handler alarms = makeHandler("Alarms");
    public static final Handler network = makeHandler("Network");
    public static final Handler audio = makeHandler("Audio");
    public static final Handler audioQuery = makeHandlerBackground("AudioQuery");
    public static final Handler location = makeHandler("Location");
    public static final Handler notification = makeHandler("Notification");
    public static final Handler binder = makeHandler("Binder");
    public static final Handler log = makeHandlerBackground("Log");
    public static final Handler config = makeHandlerBackground("Config");
    public static final Handler broadcast = makeHandlerBackground("Broadcast");

    private static volatile Handler cameraHandler;
    private static volatile Handler overlayHandler;
    private static volatile Handler rekernelHandler;
    private static volatile Handler cgroupHandler;

    public static Handler camera() {
        Handler h = cameraHandler;
        if (h != null) return h;
        synchronized (LOCK) {
            if (shutDown) return null;
            h = cameraHandler;
            if (h == null) {
                h = makeHandler("Camera");
                cameraHandler = h;
            }
            return h;
        }
    }

    public static Handler overlay() {
        Handler h = overlayHandler;
        if (h != null) return h;
        synchronized (LOCK) {
            if (shutDown) return null;
            h = overlayHandler;
            if (h == null) {
                h = makeHandler("Overlay");
                overlayHandler = h;
            }
            return h;
        }
    }

    public static Handler rekernel() {
        Handler h = rekernelHandler;
        if (h != null) return h;
        synchronized (LOCK) {
            if (shutDown) return null;
            h = rekernelHandler;
            if (h == null) {
                h = makeHandler("ReKernel");
                rekernelHandler = h;
            }
            return h;
        }
    }

    public static Handler cgroup() {
        Handler h = cgroupHandler;
        if (h != null) return h;
        synchronized (LOCK) {
            if (shutDown) return null;
            h = cgroupHandler;
            if (h == null) {
                h = makeHandlerBackground("CgroupReap");
                cgroupHandler = h;
            }
            return h;
        }
    }

    public static boolean postCamera(Runnable task) {
        Handler h = camera();
        return h != null && h.post(task);
    }

    public static boolean postOverlay(Runnable task) {
        Handler h = overlay();
        return h != null && h.post(task);
    }

    public static void clearOverlayCallbacks() {
        Handler h = overlayHandler;
        if (h != null) {
            h.removeCallbacksAndMessages(null);
        }
    }

    public static boolean postRekernel(Runnable task) {
        Handler h = rekernel();
        return h != null && h.post(task);
    }

    public static boolean postRekernelDelayed(Runnable task, long delayMs) {
        Handler h = rekernel();
        return h != null && h.postDelayed(task, delayMs);
    }

    public static boolean postCgroup(Runnable task) {
        Handler h = cgroup();
        return h != null && h.post(task);
    }

    public static Handler makeHandlerBackgroundIfActive(String str) {
        synchronized (LOCK) {
            if (shutDown) return null;
            return makeHandlerBackground(str);
        }
    }

    public static Handler makeHandlerForeground(String str) {
        return makeHandlerForeground(str, false);
    }

    public static Handler makeHandlerForeground(String str, boolean async) {
        if (async)
            return Handler.createAsync(makeLooperForeground(str));
        else
            return new Handler(makeLooperForeground(str));
    }

    public static Handler makeHandler(String str) {
        return makeHandler(str, false);
    }

    public static Handler makeHandler(String str, boolean async) {
        if (async)
            return Handler.createAsync(makeLooper(str));
        else
            return new Handler(makeLooper(str));
    }

    public static Handler makeHandlerBackground(String str) {
        return makeHandlerBackground(str, false);
    }

    public static Handler makeHandlerBackground(String str, boolean async) {
        if (async)
            return Handler.createAsync(makeLooperBackground(str));
        else return new Handler(makeLooperBackground(str));
    }

    public static Looper makeLooperForeground(String str) {
        HandlerThread handlerThread = new HandlerThread(GlobalVars.TAG + "-" + str, Process.THREAD_PRIORITY_FOREGROUND);
        handlerThread.setUncaughtExceptionHandler((t, e) -> Log.e("线程 " + t.getName() + " 出现异常: " + e));
        handlerThread.start();
        THREADS.add(handlerThread);
        return handlerThread.getLooper();
    }

    public static Looper makeLooperBackground(String str) {
        HandlerThread handlerThread = new HandlerThread(GlobalVars.TAG + "-" + str, Process.THREAD_PRIORITY_BACKGROUND);
        handlerThread.setUncaughtExceptionHandler((t, e) -> Log.e("线程 " + t.getName() + " 出现异常: " + e));
        handlerThread.start();
        THREADS.add(handlerThread);
        return handlerThread.getLooper();
    }

    public static Looper makeLooper(String str) {
        HandlerThread handlerThread = new HandlerThread(GlobalVars.TAG + "-" + str);
        handlerThread.setUncaughtExceptionHandler((t, e) -> Log.e("线程 " + t.getName() + " 出现异常: " + e));
        handlerThread.start();
        THREADS.add(handlerThread);
        return handlerThread.getLooper();
    }

    public static void shutdownForHotReload() {
        synchronized (LOCK) {
            shutDown = true;
            cameraHandler = null;
            overlayHandler = null;
            rekernelHandler = null;
            cgroupHandler = null;
            for (HandlerThread thread : THREADS) {
                try {
                    thread.getLooper().quitSafely();
                } catch (Throwable ignored) {
                }
            }
            THREADS.clear();
        }
    }
}
